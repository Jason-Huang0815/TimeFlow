package cn.shunshi.personal;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Android's JSONTokener accepts legacy non-JSON syntax. Check model output before parsing it. */
final class StrictJson {
    private static final Pattern TOKEN = Pattern.compile(
        "[\\x20\\t\\r\\n]*+(\"(?:[^\"\\\\\\x00-\\x1f]++|\\\\(?:[\"\\\\/bfnrt]|u[0-9a-fA-F]{4}))*+\""
        + "|-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|true|false|null|[\\{\\}\\[\\]:,])");

    private final String input;
    private final Matcher matcher;
    private int offset;
    private String token;

    private StrictJson(String input) {
        this.input = input;
        matcher = TOKEN.matcher(input);
    }

    static void checkObject(String input) {
        StrictJson json = new StrictJson(input);
        json.advance();
        if (!"{".equals(json.token)) throw new IllegalArgumentException();
        json.value(0);
        if (!json.token.isEmpty()) throw new IllegalArgumentException();
        for (int i = json.offset; i < input.length(); i++) {
            if (" \t\r\n".indexOf(input.charAt(i)) < 0) throw new IllegalArgumentException();
        }
    }

    private void advance() {
        if (matcher.region(offset, input.length()).lookingAt()) {
            token = matcher.group(1);
            offset = matcher.end();
        } else token = "";
    }

    private boolean take(String expected) {
        if (!expected.equals(token)) return false;
        advance();
        return true;
    }

    private void expect(String expected) {
        if (!take(expected)) throw new IllegalArgumentException();
    }

    private void value(int depth) {
        if (depth > 32 || token.isEmpty()) throw new IllegalArgumentException();
        boolean object = take("{");
        if (!object && !take("[")) {
            if ("]}:,".indexOf(token.charAt(0)) >= 0) throw new IllegalArgumentException();
            advance();
            return;
        }
        String end = object ? "}" : "]";
        if (take(end)) return;
        do {
            if (object) {
                if (!token.startsWith("\"")) throw new IllegalArgumentException();
                advance();
                expect(":");
            }
            value(depth + 1);
        } while (take(","));
        expect(end);
    }
}
