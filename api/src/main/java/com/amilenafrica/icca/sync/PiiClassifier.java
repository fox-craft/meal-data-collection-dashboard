package com.amilenafrica.icca.sync;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides whether a question holds personal information. It errs towards "yes": free text, media, device
 * identifiers and locations are personal unless an administrator or a form template says otherwise.
 */
public final class PiiClassifier {
    private PiiClassifier() {}

    private static final Set<String> TYPES = Set.of("text", "image", "audio", "video", "file", "signature", "barcode",
            "geopoint", "geotrace", "geoshape", "username", "deviceid", "phonenumber", "email", "subscriberid", "simserial");
    private static final Set<String> NAME_WORDS = Set.of("name", "names", "phone", "mobile", "tel", "telephone", "msisdn", "email",
            "passport", "nid", "idno", "idnumber", "dob", "birthdate", "address", "village", "signature", "contact", "respondent",
            "surname", "firstname", "lastname", "fullname", "reporter", "observer", "enumerator", "assessor", "assessors", "gps");
    private static final Pattern NAME = Pattern.compile("(^|_)(hh_id|id_number|national_id|id_no)($|_)");
    private static final Pattern LABEL = Pattern.compile(
            "((your|full|first|last|middle|respondent|contact|beneficiary|participant|head)('s)?\\s+(\\w+\\s+)?name)|phone|telephone|e-?mail"
                    + "|national id|\\bid number|passport|date of birth|name of (the |your )?(household )?(head|respondent|participant|beneficiary|person|child|mother|father|guardian)|\\baddress\\b", Pattern.CASE_INSENSITIVE);

    public static boolean isPersonal(String name, String type, String label) {
        if (TYPES.contains(type)) return true;
        String n = name == null ? "" : name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        if (NAME.matcher(n).find() || Arrays.stream(n.split("_")).anyMatch(NAME_WORDS::contains)) return true;
        return label != null && LABEL.matcher(label).find();
    }
}
