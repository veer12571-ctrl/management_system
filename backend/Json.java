import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON reader/writer used by the HttpServer handlers (no external dependency). */
public final class Json {

    private Json() {}

    public static String escape(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                case '/': out.append("\\/"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.toString();
    }

    public static String str(String value) {
        return "\"" + escape(value) + "\"";
    }

    /** Parses a JSON object. Returns an empty map for blank input. */
    public static Map<String, Object> parseObject(String text) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (text == null || text.trim().isEmpty()) return result;
        Parser p = new Parser(text);
        Object parsed = p.parse();
        p.skipWhitespace();
        if (!p.atEnd()) throw new IllegalArgumentException("Unexpected trailing JSON content");
        if (parsed instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) parsed).entrySet()) {
                result.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        return result;
    }

    public static String string(Map<String, Object> object, String key) {
        Object value = object == null ? null : object.get(key);
        if (value == null) return "";
        if (value instanceof String) return ((String) value).trim();
        return String.valueOf(value).trim();
    }

    public static int integer(Map<String, Object> object, String key, int fallback) {
        try {
            return Integer.parseInt(string(object, key));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static boolean contains(Map<String, Object> object, String key) {
        return object != null && object.containsKey(key);
    }

    /** {"success":..,"message":"..","data":<rawData>} - rawData may be an object, array or empty. */
    public static String response(boolean success, String message, String rawData) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"success\":").append(success);
        if (message != null) sb.append(",\"message\":").append(str(message));
        if (rawData != null && !rawData.isEmpty()) sb.append(",\"data\":").append(rawData);
        if (!success && message != null) sb.append(",\"error\":").append(str(message));
        return sb.append("}").toString();
    }

    public static String error(String message) {
        return response(false, message, null);
    }

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) { this.src = src; }

        boolean atEnd() { return pos >= src.length(); }

        void skipWhitespace() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }

        Object parse() {
            skipWhitespace();
            if (atEnd()) throw new IllegalArgumentException("Empty JSON value");
            char c = src.charAt(pos);
            if (c == '{') return parseObjectValue();
            if (c == '[') return parseArrayValue();
            if (c == '"') return parseString();
            if (c == 't') return expectLiteral("true", Boolean.TRUE);
            if (c == 'f') return expectLiteral("false", Boolean.FALSE);
            if (c == 'n') return expectLiteral("null", null);
            return parseNumber();
        }

        private Map<String, Object> parseObjectValue() {
            pos++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (!atEnd() && src.charAt(pos) == '}') { pos++; return map; }
            while (true) {
                skipWhitespace();
                if (atEnd() || src.charAt(pos) != '"') throw new IllegalArgumentException("Expected JSON key");
                String key = parseString();
                skipWhitespace();
                if (atEnd() || src.charAt(pos) != ':') throw new IllegalArgumentException("Expected ':'");
                pos++;
                map.put(key, parse());
                skipWhitespace();
                if (atEnd()) throw new IllegalArgumentException("Unterminated JSON object");
                char sep = src.charAt(pos++);
                if (sep == '}') break;
                if (sep != ',') throw new IllegalArgumentException("Expected ',' or '}'");
            }
            return map;
        }

        private List<Object> parseArrayValue() {
            pos++;
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (!atEnd() && src.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.add(parse());
                skipWhitespace();
                if (atEnd()) throw new IllegalArgumentException("Unterminated JSON array");
                char sep = src.charAt(pos++);
                if (sep == ']') break;
                if (sep != ',') throw new IllegalArgumentException("Expected ',' or ']'");
            }
            return list;
        }

        private String parseString() {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (!atEnd()) {
                char c = src.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (atEnd()) break;
                    char e = src.charAt(pos++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > src.length()) throw new IllegalArgumentException("Bad unicode escape");
                            sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default: throw new IllegalArgumentException("Bad JSON escape");
                    }
                } else {
                    if (c < 0x20) throw new IllegalArgumentException("Control character in JSON string");
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        private Object expectLiteral(String literal, Object value) {
            if (!src.startsWith(literal, pos)) throw new IllegalArgumentException("Invalid JSON literal");
            pos += literal.length();
            return value;
        }

        private Number parseNumber() {
            int start = pos;
            while (!atEnd() && (Character.isDigit(src.charAt(pos))
                    || src.charAt(pos) == '-' || src.charAt(pos) == '+'
                    || src.charAt(pos) == '.' || src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) pos++;
            if (start == pos) throw new IllegalArgumentException("Invalid JSON value");
            String number = src.substring(start, pos);
            if (number.contains(".") || number.contains("e") || number.contains("E")) {
                return Double.parseDouble(number);
            }
            try {
                return Long.parseLong(number);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid JSON number");
            }
        }
    }
}
