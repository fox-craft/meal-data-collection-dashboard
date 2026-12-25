package com.amilenafrica.icca.source;

import java.util.List;

/**
 * A form definition in XLSForm terms. Field types are XLSForm types (text, integer, decimal, select_one,
 * select_multiple, date, dateTime, geopoint, geotrace, geoshape, image, calculate, begin_repeat, ...).
 */
public record FormSchema(String formId, List<Field> fields, List<Choice> choices) {
    public record Field(String name, String path, String type, String label, String listName) {}
    public record Choice(String listName, String name, String label) {}
}
