package com.cabinet.support;

/** Tiny JSON object builder for request bodies (strings, numbers, booleans, null). */
public final class Json {

    private Json() {
    }

    /** {@code Json.of("email", "a@b.c", "consent", true, "phone", null)}. */
    public static String of(Object... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("key/value pairs expected");
        }
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < keyValues.length; i += 2) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(quote(String.valueOf(keyValues[i]))).append(':').append(value(keyValues[i + 1]));
        }
        return sb.append('}').toString();
    }

    /** Object from a map (insertion order kept); lets tests override one field of a base body. */
    public static String of(java.util.Map<String, ?> fields) {
        Object[] keyValues = new Object[fields.size() * 2];
        int i = 0;
        for (var e : fields.entrySet()) {
            keyValues[i++] = e.getKey();
            keyValues[i++] = e.getValue();
        }
        return of(keyValues);
    }

    private static String value(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof Number || v instanceof Boolean) {
            return v.toString();
        }
        return quote(v.toString());
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
