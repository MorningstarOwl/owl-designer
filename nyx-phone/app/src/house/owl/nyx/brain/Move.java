package house.owl.nyx.brain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Her first move on something she heard: a tool with its arguments, "ask_big_brain", or "none" (she answers
 * herself). `by` says who decided: "rule" (no model ran) or "model". Plain Java, so the routing can be tested on
 * any JVM.
 */
public final class Move {
    public final String tool;
    public final Map<String, Object> args = new LinkedHashMap<>();
    public String by = "rule";
    /** For the big brain and the log: why (the rule's category or the model's reason). */
    public String why = "";
    /** A safety moment (smoke, gas, someone hurt): no flirting, calm and clear. */
    public boolean safety;

    public Move(String tool) {
        this.tool = tool;
    }

    public Move arg(String k, Object v) {
        if (v != null) args.put(k, v);
        return this;
    }

    public String str(String k) {
        Object v = args.get(k);
        return v == null ? null : v.toString();
    }

    public String json() {
        StringBuilder b = new StringBuilder("{\"tool\":").append(q(tool)).append(",\"args\":{");
        boolean first = true;
        for (Map.Entry<String, Object> e : args.entrySet()) {
            if (!first) b.append(',');
            first = false;
            b.append(q(e.getKey())).append(':');
            Object v = e.getValue();
            if (v instanceof Number || v instanceof Boolean) b.append(v);
            else b.append(q(String.valueOf(v)));
        }
        b.append("},\"by\":").append(q(by)).append(",\"why\":").append(q(why));
        if (safety) b.append(",\"safety\":true");
        return b.append('}').toString();
    }

    static String q(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    @Override
    public String toString() {
        return json();
    }
}
