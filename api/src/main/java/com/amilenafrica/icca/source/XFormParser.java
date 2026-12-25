package com.amilenafrica.icca.source;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.*;

/**
 * Reads an XForm (what every XLSForm is converted to) into the common schema. Used by platforms that publish
 * the XForm rather than the XLSForm, such as ODK Central.
 */
public final class XFormParser {
    private XFormParser() {}

    private static final class Control {
        String type, label, list;
    }

    public static FormSchema parse(byte[] xml) {
        Element root;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);   // no XXE
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            root = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml)).getDocumentElement();
        } catch (Exception e) {
            throw new SourceException("The form definition is not a readable XForm", e);
        }
        Element model = descendant(root, "model");
        Element body = child(root, "body");
        if (model == null) throw new SourceException("The form definition has no model");

        Element primary = null;
        Map<String, List<Map<String, String>>> instances = new HashMap<>();
        for (Element i : children(model, "instance")) {
            String id = i.getAttribute("id");
            if (primary == null && id.isEmpty()) primary = first(i);
            else {
                List<Map<String, String>> items = new ArrayList<>();
                Element r = first(i);
                if (r != null) for (Element item : children(r, null)) {
                    Map<String, String> m = new HashMap<>();
                    for (Element c : children(item, null)) m.put(c.getLocalName(), c.getTextContent().trim());
                    items.add(m);
                }
                instances.put(id, items);
            }
        }
        if (primary == null) throw new SourceException("The form definition has no data instance");

        Map<String, String> texts = itext(model);
        Map<String, Element> binds = new HashMap<>();
        for (Element b : children(model, "bind")) binds.put(b.getAttribute("nodeset"), b);

        Map<String, Control> controls = new HashMap<>();
        Set<String> repeats = new HashSet<>();
        List<FormSchema.Choice> choices = new ArrayList<>();
        Set<String> seenLists = new HashSet<>();
        if (body != null) walkBody(body, texts, instances, controls, repeats, choices, seenLists);

        List<FormSchema.Field> fields = new ArrayList<>();
        walkData(primary, "/" + primary.getLocalName(), "", binds, controls, repeats, fields);
        String formId = primary.getAttribute("id");
        return new FormSchema(formId.isEmpty() ? null : formId, fields, choices);
    }

    private static void walkData(Element parent, String path, String relative, Map<String, Element> binds,
                                 Map<String, Control> controls, Set<String> repeats, List<FormSchema.Field> out) {
        Set<String> seen = new HashSet<>();           // repeat templates appear twice
        for (Element e : children(parent, null)) {
            String name = e.getLocalName(), p = path + "/" + name, rel = relative.isEmpty() ? name : relative + "/" + name;
            if (name.equals("meta") || !seen.add(name)) continue;
            boolean repeat = repeats.contains(p);
            if (repeat || !children(e, null).isEmpty()) {
                if (repeat) out.add(new FormSchema.Field(name, rel, "begin_repeat", label(controls, p), null));
                walkData(e, p, rel, binds, controls, repeats, out);
                continue;
            }
            Control c = controls.get(p);
            out.add(new FormSchema.Field(name, rel, type(binds.get(p), c), c == null ? null : c.label, c == null ? null : c.list));
        }
    }

    private static String label(Map<String, Control> controls, String path) {
        Control c = controls.get(path);
        return c == null ? null : c.label;
    }

    private static String type(Element bind, Control control) {
        if (control != null && control.type != null) return control.type;
        if (bind == null) return "text";
        String preload = attribute(bind, "preload"), params = attribute(bind, "preloadParams");
        if ("property".equals(preload)) {
            return switch (params) {
                case "deviceid", "username", "phonenumber", "email", "subscriberid", "simserial" -> params;
                default -> "text";
            };
        }
        if ("timestamp".equals(preload)) return "start".equals(params) ? "start" : "end";
        if ("date".equals(preload)) return "today";
        if (!bind.getAttribute("calculate").isEmpty()) return "calculate";
        String t = bind.getAttribute("type");
        t = t.substring(t.indexOf(':') + 1);
        return switch (t) {
            case "int" -> "integer";
            case "decimal", "date", "dateTime", "time", "geopoint", "geotrace", "geoshape", "barcode" -> t;
            case "binary" -> "file";
            default -> "text";
        };
    }

    private static void walkBody(Element e, Map<String, String> texts, Map<String, List<Map<String, String>>> instances,
                                 Map<String, Control> controls, Set<String> repeats, List<FormSchema.Choice> choices, Set<String> seenLists) {
        for (Element c : children(e, null)) {
            String tag = c.getLocalName();
            String ref = c.getAttribute("ref").isEmpty() ? c.getAttribute("nodeset") : c.getAttribute("ref");
            if (tag.equals("repeat")) repeats.add(ref);
            if (tag.equals("group") || tag.equals("repeat")) {
                if (!ref.isEmpty() && child(c, "label") != null) {
                    Control g = controls.computeIfAbsent(ref, k -> new Control());
                    g.label = text(child(c, "label"), texts);
                }
                walkBody(c, texts, instances, controls, repeats, choices, seenLists);
                continue;
            }
            if (ref.isEmpty()) continue;
            Control control = controls.computeIfAbsent(ref, k -> new Control());
            control.label = text(child(c, "label"), texts);
            String media = c.getAttribute("mediatype");
            switch (tag) {
                case "select1" -> control.type = "select_one";
                case "select" -> control.type = "select_multiple";
                case "rank" -> control.type = "rank";
                case "upload" -> control.type = media.startsWith("image") ? "image" : media.startsWith("audio") ? "audio"
                        : media.startsWith("video") ? "video" : "file";
                default -> { }
            }
            if (!tag.startsWith("select") && !tag.equals("rank")) continue;

            Element itemset = child(c, "itemset");
            if (itemset != null) {
                String nodeset = itemset.getAttribute("nodeset");
                int a = nodeset.indexOf("instance('"), b = nodeset.indexOf("')", a + 10);
                if (a < 0 || b < 0) continue;
                String list = nodeset.substring(a + 10, b);
                control.list = list;
                if (!seenLists.add(list)) continue;
                String valueRef = child(itemset, "value") == null ? "name" : child(itemset, "value").getAttribute("ref");
                String labelRef = child(itemset, "label") == null ? "label" : child(itemset, "label").getAttribute("ref");
                for (Map<String, String> item : instances.getOrDefault(list, List.of())) {
                    String value = item.get(valueRef);
                    if (value == null) continue;
                    String label = labelRef.startsWith("jr:itext(") ? texts.get(item.get(labelRef.substring(9, labelRef.length() - 1))) : item.get(labelRef);
                    choices.add(new FormSchema.Choice(list, value, label));
                }
            } else {
                String list = ref.substring(ref.lastIndexOf('/') + 1);
                control.list = list;
                for (Element item : children(c, "item")) {
                    Element v = child(item, "value");
                    if (v != null) choices.add(new FormSchema.Choice(list, v.getTextContent().trim(), text(child(item, "label"), texts)));
                }
                seenLists.add(list);
            }
        }
    }

    /** Text of the default (else first) translation, by itext id. */
    private static Map<String, String> itext(Element model) {
        Map<String, String> out = new HashMap<>();
        Element itext = child(model, "itext");
        if (itext == null) return out;
        List<Element> translations = children(itext, "translation");
        Element t = translations.stream().filter(x -> !x.getAttribute("default").isEmpty()).findFirst()
                .orElse(translations.isEmpty() ? null : translations.get(0));
        if (t == null) return out;
        for (Element text : children(t, "text")) {
            for (Element v : children(text, "value")) {
                if (v.getAttribute("form").isEmpty()) { out.put(text.getAttribute("id"), v.getTextContent().trim()); break; }
            }
        }
        return out;
    }

    private static String text(Element label, Map<String, String> texts) {
        if (label == null) return null;
        String ref = label.getAttribute("ref");
        String s = ref.startsWith("jr:itext('") ? texts.get(ref.substring(10, ref.length() - 2)) : label.getTextContent().trim();
        return s == null || s.isEmpty() ? null : s;
    }

    private static String attribute(Element e, String local) {
        var attrs = e.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            if (local.equals(attrs.item(i).getLocalName())) return attrs.item(i).getNodeValue();
        }
        return "";
    }

    private static List<Element> children(Element e, String local) {
        List<Element> out = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && (local == null || local.equals(c.getLocalName()))) out.add(c);
        }
        return out;
    }

    private static Element child(Element e, String local) {
        List<Element> c = children(e, local);
        return c.isEmpty() ? null : c.get(0);
    }

    private static Element first(Element e) { return child(e, null); }

    private static Element descendant(Element e, String local) {
        var list = e.getElementsByTagNameNS("*", local);
        return list.getLength() == 0 ? null : (Element) list.item(0);
    }
}
