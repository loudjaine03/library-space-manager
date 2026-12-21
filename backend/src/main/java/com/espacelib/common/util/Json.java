package com.espacelib.common.util;

import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonParseException;
import org.bson.json.JsonWriterSettings;

/**
 * Small JSON helper built on the BSON library that already ships with the
 * MongoDB driver, so no extra JSON dependency is needed.
 */
public final class Json {

    private static final JsonWriterSettings SETTINGS =
        JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).build();

    private Json() {}

    public static String write(Document d) {
        return d.toJson(SETTINGS);
    }

    public static Document parse(String s) {
        try {
            return Document.parse(s);
        } catch (JsonParseException | IllegalArgumentException e) {
            throw new Validator.ValidationException("Malformed JSON");
        }
    }

    public static String str(Document d, String key) {
        Object v = d.get(key);
        return v == null ? null : v.toString();
    }
}
