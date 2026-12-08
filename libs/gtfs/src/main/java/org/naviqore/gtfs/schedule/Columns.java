package org.naviqore.gtfs.schedule;

import org.apache.commons.csv.CSVRecord;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * The columns of a GTFS file, resolved once from its header, by which the fields of its records are read: a field is
 * looked up by its name in lower case, as GTFS names fields, and read by its index. A record that leaves out its last,
 * empty fields has them empty, as has a record of a file without the column.
 */
final class Columns {

    private final Map<String, Integer> indices;

    private Columns(Map<String, Integer> indices) {
        this.indices = indices;
    }

    /**
     * Resolves the columns of a header.
     *
     * @param fileName the file the header is the one of, to name it in a failure
     * @param header   the names of the columns
     * @param required the names of the columns the file must have
     * @throws GtfsFormatException if the header lacks a required column
     */
    static Columns of(String fileName, List<String> header, List<String> required) {
        Map<String, Integer> indices = HashMap.newHashMap(header.size());
        for (int i = 0; i < header.size(); i++) {
            // of columns of the same name, the first is read
            indices.putIfAbsent(header.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        for (String name : required) {
            if (!indices.containsKey(name)) {
                throw new GtfsFormatException(fileName, name);
            }
        }
        return new Columns(indices);
    }

    /**
     * Parses a value, failing as an invalid field if it does not follow the format of the field.
     */
    static <T> T parse(String name, String value, Function<String, T> parser) {
        try {
            return parser.apply(value);
        } catch (RuntimeException e) {
            throw new InvalidFieldException(name, value, e);
        }
    }

    /**
     * The value of a field, or empty where the file has no such column or the record leaves the field out.
     */
    String get(CSVRecord record, String name) {
        Integer index = indices.get(name);
        return index == null || index >= record.size() ? "" : record.get(index);
    }

    /**
     * The value of a field that must not be empty, such as an id.
     *
     * @throws InvalidFieldException if the field is empty
     */
    String required(CSVRecord record, String name) {
        String value = get(record, name);
        if (value.isEmpty()) {
            throw new InvalidFieldException(name, value, new IllegalArgumentException("A required field is empty"));
        }
        return value;
    }

    /**
     * Parses the value of a field.
     *
     * @throws InvalidFieldException if the value does not follow the format of the field
     */
    <T> T parse(CSVRecord record, String name, Function<String, T> parser) {
        return parse(name, get(record, name), parser);
    }

    /**
     * Parses the value of a field, or its default where the field is empty.
     *
     * @throws InvalidFieldException if the value does not follow the format of the field
     */
    <T> T parseOrDefault(CSVRecord record, String name, String defaultValue, Function<String, T> parser) {
        String value = get(record, name);
        return parse(name, value.isEmpty() ? defaultValue : value, parser);
    }

}
