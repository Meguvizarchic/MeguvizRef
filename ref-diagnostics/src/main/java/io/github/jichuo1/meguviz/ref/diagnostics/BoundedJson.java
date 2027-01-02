// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small, bounded JSON codec for the diagnostics value schema; never instantiates arbitrary objects. */
final class BoundedJson {
    static final int MAX_BYTES = 65536;
    private final String input;
    private int position;
    private int nodes;
    private BoundedJson(String input) { this.input = input; }

    static Object decode(byte[] bytes) {
        if (bytes.length > MAX_BYTES) throw invalid("record too large");
        final String input;
        try {
            input = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException badEncoding) { throw invalid("invalid UTF-8"); }
        BoundedJson parser = new BoundedJson(input);
        Object result = parser.value(0);
        parser.whitespace();
        if (parser.position != input.length()) throw invalid("trailing data");
        return result;
    }

    static byte[] encode(Object value) {
        StringBuilder text = new StringBuilder(256);
        append(text, value, 0, new int[1]);
        if (text.length() > MAX_BYTES) throw invalid("record too large");
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw invalid("record too large");
        return bytes;
    }
    /** For output that is never read back as a record: only depth is limited, because the value is already in memory. */
    static byte[] encodeUnbounded(Object value) {
        StringBuilder text = new StringBuilder(256);
        append(text, value, 0, null);
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    private Object value(int depth) {
        if (depth > 16 || ++nodes > 4096) throw invalid("depth or node limit");
        whitespace();
        if (position == input.length()) throw invalid("truncated value");
        char c = input.charAt(position);
        if (c == '"') return string();
        if (c == '{') {
            position++;
            Map<String, Object> result = new LinkedHashMap<>();
            whitespace();
            if (take('}')) return result;
            do {
                whitespace();
                String key = string();
                whitespace();
                require(':');
                if (result.containsKey(key)) throw invalid("duplicate key");
                result.put(key, value(depth + 1));
                whitespace();
                if (take('}')) return result;
                require(',');
            } while (true);
        }
        if (c == '[') {
            position++;
            List<Object> result = new ArrayList<>();
            whitespace();
            if (take(']')) return result;
            do {
                result.add(value(depth + 1));
                whitespace();
                if (take(']')) return result;
                require(',');
            } while (true);
        }
        if (input.startsWith("true", position)) { position += 4; return true; }
        if (input.startsWith("false", position)) { position += 5; return false; }
        if (input.startsWith("null", position)) { position += 4; return null; }
        int start = position;
        take('-');
        if (take('0')) {
            if (position < input.length() && Character.isDigit(input.charAt(position))) throw invalid("leading zero");
        } else {
            int digits = position;
            while (position < input.length() && input.charAt(position) >= '0' && input.charAt(position) <= '9') position++;
            if (position == digits) throw invalid("expected integer");
        }
        try { return Long.valueOf(input.substring(start, position)); }
        catch (NumberFormatException failure) { throw invalid("integer out of range"); }
    }

    private String string() {
        require('"');
        int start = position;
        StringBuilder result = null;
        while (position < input.length()) {
            char c = input.charAt(position);
            if (c == '"') {
                String value = result == null ? input.substring(start, position) : result.toString();
                position++;
                return value;
            }
            if (c < 32) throw invalid("unescaped control character");
            if (c == '\\') {
                if (result == null) {
                    result = new StringBuilder();
                    result.append(input, start, position);
                }
                position++;
                if (position == input.length()) throw invalid("truncated escape");
                c = input.charAt(position++);
                switch (c) {
                    case '"': case '\\': case '/': result.append(c); break;
                    case 'b': result.append('\b'); break;
                    case 'f': result.append('\f'); break;
                    case 'n': result.append('\n'); break;
                    case 'r': result.append('\r'); break;
                    case 't': result.append('\t'); break;
                    case 'u':
                        int code = unicodeEscape();
                        if (Character.isHighSurrogate((char) code)) {
                            if (input.length() - position < 6 || input.charAt(position) != '\\' || input.charAt(position + 1) != 'u') {
                                throw invalid("unpaired high surrogate");
                            }
                            position += 2;
                            int low = unicodeEscape();
                            if (!Character.isLowSurrogate((char) low)) {
                                throw invalid("unpaired high surrogate");
                            }
                            if (result.length() + 2 > 8192) throw invalid("string too large");
                            result.append((char) code).append((char) low);
                            continue;
                        }
                        if (Character.isLowSurrogate((char) code)) {
                            throw invalid("unpaired low surrogate");
                        }
                        result.append((char) code);
                        break;
                    default: throw invalid("invalid escape");
                }
                if (result.length() > 8192) throw invalid("string too large");
            } else {
                position++;
                if (result == null) {
                    if (position - start > 8192) throw invalid("string too large");
                } else {
                    result.append(c);
                    if (result.length() > 8192) throw invalid("string too large");
                }
            }
        }
        throw invalid("unterminated string");
    }

    private int unicodeEscape() {
        if (input.length() - position < 4) throw invalid("truncated unicode escape");
        int code = 0;
        for (int i = 0; i < 4; i++) {
            int digit = hexDigit(input.charAt(position++));
            if (digit < 0) throw invalid("invalid unicode escape");
            code = (code << 4) | digit;
        }
        return code;
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }

    /** {@code nodes} counts values against the record limits; null disables every limit except depth. */
    private static void append(StringBuilder out, Object value, int depth, int[] nodes) {
        if (depth > 16 || nodes != null && (++nodes[0] > 4096 || out.length() > MAX_BYTES)) throw invalid("output limit");
        if (value == null || value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            out.append(value);
        } else if (value instanceof String) {
            appendString(out, (String) value, nodes != null);
        } else if (value instanceof Map) {
            out.append('{');
            boolean separator = false;
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (!(entry.getKey() instanceof String)) throw invalid("key must be string");
                if (separator) out.append(',');
                appendString(out, (String) entry.getKey(), nodes != null);
                out.append(':');
                append(out, entry.getValue(), depth + 1, nodes);
                separator = true;
            }
            out.append('}');
        } else if (value instanceof Iterable) {
            out.append('[');
            boolean separator = false;
            for (Object item : (Iterable<?>) value) {
                if (separator) out.append(',');
                append(out, item, depth + 1, nodes);
                separator = true;
            }
            out.append(']');
        } else throw invalid("unsupported value type");
    }

    private static void appendString(StringBuilder out, String text, boolean bounded) {
        if (bounded && text.length() > 8192) throw invalid("string too large");
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 32 || Character.isSurrogate(c)) {
                out.append("\\u");
                String hex = Integer.toHexString(c);
                for (int pad = hex.length(); pad < 4; pad++) out.append('0');
                out.append(hex);
            } else out.append(c);
        }
        out.append('"');
        if (bounded && out.length() > MAX_BYTES) throw invalid("output limit");
    }
    private void whitespace() {
        while (position < input.length()) {
            char c = input.charAt(position);
            if (c != ' ' && c != '\n' && c != '\r' && c != '\t') break;
            position++;
        }
    }
    private boolean take(char expected) {
        if (position < input.length() && input.charAt(position) == expected) { position++; return true; }
        return false;
    }
    private void require(char expected) { if (!take(expected)) throw invalid("expected " + expected); }
    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(message); }
}
