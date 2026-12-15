package io.github.hoyeonlyu.pluginsp;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Changes single values in a YAML file without rewriting it, so comments and layout stay untouched.
 * Only handles "key: value" at the top level or one level inside a "section:" block, which is all the
 * Geyser / ViaVersion options here need. Returns null when the key isn't there, so callers never guess.
 */
public final class YamlEdit {
	private static final Pattern KEY_LINE = Pattern.compile("^(\\s*)([A-Za-z0-9_.-]+):(\\s*)(.*?)(\\s+#.*)?$");

	private YamlEdit() {}

	/** @param section null for a top-level key */
	public static @Nullable String get(String yaml, @Nullable String section, String key) {
		List<String> lines = lines(yaml);
		int idx = find(lines, section, key);
		if (idx < 0) return null;
		Matcher m = KEY_LINE.matcher(lines.get(idx));
		return m.matches() ? unquote(m.group(4)) : null;
	}

	/**
	 * @param rawValue YAML text for the value (already quoted / a flow list if needed)
	 * @return the new file text, or null if the key wasn't found
	 */
	public static @Nullable String set(String yaml, @Nullable String section, String key, String rawValue) {
		List<String> lines = lines(yaml);
		int idx = find(lines, section, key);
		if (idx < 0) return null;
		Matcher m = KEY_LINE.matcher(lines.get(idx));
		if (!m.matches()) return null;
		String indent = m.group(1);
		String comment = m.group(5) == null ? "" : m.group(5);
		lines.set(idx, indent + m.group(2) + ": " + rawValue + comment);
		// a block list ("key:" followed by "- item" lines) is replaced by the flow value above
		if (m.group(4).isEmpty()) {
			int i = idx + 1;
			while (i < lines.size()) {
				String l = lines.get(i);
				String t = l.trim();
				if (t.startsWith("- ") || t.equals("-")) {
					if (indentOf(l) < indent.length()) break;
					lines.remove(i);
				} else break;
			}
		}
		return String.join("\n", lines); // split(-1) kept the trailing empty line, so a final newline survives
	}

	public static String quote(String s) {
		return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	public static String flowList(List<String> items) {
		List<String> q = new ArrayList<>();
		for (String i : items) q.add(quote(i));
		return "[" + String.join(", ", q) + "]";
	}

	/** Parses a flow list like ["<1.20", "1.20.1"]; returns an empty list for anything else. */
	public static List<String> parseFlowList(@Nullable String raw) {
		List<String> out = new ArrayList<>();
		if (raw == null) return out;
		String t = raw.trim();
		if (!t.startsWith("[") || !t.endsWith("]")) return out;
		for (String part : t.substring(1, t.length() - 1).split(",")) {
			String v = unquote(part.trim());
			if (!v.isEmpty()) out.add(v);
		}
		return out;
	}

	private static int find(List<String> lines, @Nullable String section, String key) {
		int start = 0, end = lines.size();
		int wantIndent = 0;
		if (section != null) {
			int s = -1;
			for (int i = 0; i < lines.size(); i++) {
				Matcher m = KEY_LINE.matcher(lines.get(i));
				if (m.matches() && m.group(1).isEmpty() && m.group(2).equals(section) && m.group(4).isEmpty()) {
					s = i;
					break;
				}
			}
			if (s < 0) return -1;
			start = s + 1;
			end = lines.size();
			wantIndent = -1;
			for (int i = start; i < lines.size(); i++) {
				String l = lines.get(i);
				if (l.isBlank() || l.trim().startsWith("#")) continue;
				int ind = indentOf(l);
				if (ind == 0) {
					end = i;
					break;
				}
				if (wantIndent < 0) wantIndent = ind;
			}
			if (wantIndent < 0) return -1;
		}
		for (int i = start; i < end; i++) {
			String l = lines.get(i);
			if (l.isBlank() || l.trim().startsWith("#")) continue;
			Matcher m = KEY_LINE.matcher(l);
			if (m.matches() && m.group(1).length() == wantIndent && m.group(2).equals(key)) return i;
		}
		return -1;
	}

	private static int indentOf(String l) {
		int i = 0;
		while (i < l.length() && (l.charAt(i) == ' ' || l.charAt(i) == '\t')) i++;
		return i;
	}

	private static List<String> lines(String yaml) {
		return new ArrayList<>(List.of(yaml.replace("\r\n", "\n").split("\n", -1)));
	}

	private static String unquote(String v) {
		v = v.trim();
		if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
			return v.substring(1, v.length() - 1);
		}
		return v;
	}
}
