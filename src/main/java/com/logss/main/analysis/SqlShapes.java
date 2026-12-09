package com.logss.main.analysis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns SQL into its "shape": the same statement with every value replaced by ?, so the queries of a loop,
 * which differ only in their ids, become equal.
 * <pre>
 * SELECT * FROM users WHERE id IN (1, 2, 3) AND name = 'x'   →   select * from users where id in (?) and name = ?
 * </pre>
 */
public final class SqlShapes {

    // Both only ever see ?, commas, parentheses and spaces, so they cannot backtrack badly.
    private static final Pattern VALUE_LIST = Pattern.compile("\\( ?\\?(?: ?, ?\\?)+ ?\\)");
    private static final Pattern ROW_LIST = Pattern.compile("\\(\\?\\)(?: ?, ?\\(\\?\\))+");

    private SqlShapes() {}

    public static String normalize(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        int length = sql.length();
        int i = 0;

        while (i < length) {
            char c = sql.charAt(i);

            if (Character.isWhitespace(c)) {
                if (!out.isEmpty() && out.charAt(out.length() - 1) != ' ') out.append(' ');
                i++;
            } else if (c == '\'') {
                // A string literal; '' inside it is an escaped quote. Scanned by hand: a regex overflows on long ones.
                i++;
                while (i < length) {
                    if (sql.charAt(i) == '\'') {
                        if (i + 1 < length && sql.charAt(i + 1) == '\'') {
                            i += 2;
                            continue;
                        }
                        break;
                    }
                    i++;
                }
                i++;
                out.append('?');
            } else if (c == '"' || c == '`') {
                // A quoted identifier: keep it as written.
                int end = sql.indexOf(c, i + 1);
                end = end < 0 ? length : end + 1;
                out.append(sql, i, end);
                i = end;
            } else if (Character.isDigit(c) && !endsWithIdentifier(out)) {
                // A number, unless it is part of a name such as ai1_0.
                while (i < length && (Character.isDigit(sql.charAt(i)) || sql.charAt(i) == '.')) i++;
                out.append('?');
            } else if (c == '$' && i + 1 < length && Character.isDigit(sql.charAt(i + 1)) && !endsWithIdentifier(out)) {
                // A numbered placeholder, $1.
                i++;
                while (i < length && Character.isDigit(sql.charAt(i))) i++;
                out.append('?');
            } else {
                out.append(Character.toLowerCase(c));
                i++;
            }
        }

        String shape = out.toString().trim();
        shape = VALUE_LIST.matcher(shape).replaceAll("(?)");   // in (1, 2, 3)        → in (?)
        shape = ROW_LIST.matcher(shape).replaceAll("(?)");     // values (?), (?), (?) → values (?)
        return shape;
    }

    /** A short, stable id for a shape, the same in every request. */
    public static String hash(String shape) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(shape.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The first word of a shape, upper case: SELECT, INSERT, ... */
    public static String operation(String shape) {
        int space = shape.indexOf(' ');
        return (space < 0 ? shape : shape.substring(0, space)).toUpperCase(Locale.ROOT);
    }

    private static boolean endsWithIdentifier(StringBuilder out) {
        if (out.isEmpty()) return false;
        char last = out.charAt(out.length() - 1);
        return Character.isLetterOrDigit(last) || last == '_' || last == '$';
    }
}
