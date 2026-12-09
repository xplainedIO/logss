package com.logss.main.traces.helpers;

import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.KeyValue;

import java.util.*;

public final class Attributes {

    private Attributes() {}

    public static Map<String, Object> toMap(List<KeyValue> keyValues) {

        Map<String, Object> values = new LinkedHashMap<>();

        for (KeyValue keyValue : keyValues) {
            values.put(keyValue.getKey(), toJava(keyValue.getValue()));
        }

        return values;
    }

    static Object toJava(AnyValue value) {
        return switch (value.getValueCase()) {
            case STRING_VALUE -> value.getStringValue();
            case INT_VALUE -> value.getIntValue();
            case BOOL_VALUE -> value.getBoolValue();
            case DOUBLE_VALUE -> value.getDoubleValue();
            case ARRAY_VALUE -> value.getArrayValue().getValuesList().stream().map(Attributes::toJava).toList();
            case KVLIST_VALUE -> toMap(value.getKvlistValue().getValuesList());
            case BYTES_VALUE -> HexFormat.of().formatHex(value.getBytesValue().toByteArray());
            default -> null;
        };
    }

    public static String str(Map<String, Object> attrs, String... keys) {

        for (String key : keys) {
            Object value = attrs.get(key);

            if (value != null) {
                return value.toString();
            }
        }

        return null;
    }

    public static Long lng(Map<String, Object> attrs, String... keys) {
        for (String key : keys) {
            Object value = attrs.get(key);
            if (value instanceof Number number) {
                return number.longValue();
            }
        }
        return null;
    }

    public static boolean bool(Map<String, Object> attrs, String key) {
        return Boolean.TRUE.equals(attrs.get(key)) || "true".equals(attrs.get(key));
    }

    public static Integer integer(Map<String, Object> attrs, String... keys) {
        for (String key : keys) {

            Object value = attrs.get(key);

            if (value instanceof Number number) {
                return number.intValue();
            }

            if (value instanceof String text) {
                try {
                    return Integer.parseInt(text);
                } catch (NumberFormatException ignored) {
                }
            }
        }

        return null;
    }
}
