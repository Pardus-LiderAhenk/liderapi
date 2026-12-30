package tr.org.lider.utils;

import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

/**
 * Hides passwords and other secrets in data that is written to operation
 * logs or application logs. JSON is masked by key, other text by
 * "key=value" or "key: value" pairs. Data without secrets is returned as it
 * is.
 */
public final class SensitiveDataMasker {

	/** Same mask as ahenk uses. */
	public static final String MASK = "********";

	private static final String SENSITIVE = "password|passwd|parola|secret|token|pkey|privatekey|authkey";

	private static final Pattern SENSITIVE_KEY = Pattern.compile(".*(" + SENSITIVE + ").*",
			Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

	/*
	 * A key is a whole run of name characters, and its value is read once,
	 * right after it: every character is looked at a fixed number of times, so
	 * long or crafted text (registration messages are masked before the sender
	 * is known) cannot use up the CPU.
	 */
	private static final Pattern KEY = Pattern.compile("(?<![\\w.-])[\\w.-]+");

	private static final Pattern VALUE = Pattern.compile("\\s*[=:]\\s*([^&\\s,;]+)");

	private static final Pattern ANY_SENSITIVE = Pattern.compile(SENSITIVE, Pattern.CASE_INSENSITIVE);

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private SensitiveDataMasker() {
	}

	public static String mask(String raw) {
		if (raw == null || raw.isEmpty() || !containsSensitiveKey(raw)) {
			return raw;
		}
		JsonNode tree = readTree(raw);
		if (tree == null) {
			return maskKeyValues(raw);
		}
		if (!maskNode(tree, false)) {
			return raw;
		}
		try {
			return MAPPER.writeValueAsString(tree);
		} catch (JsonProcessingException e) {
			return maskKeyValues(raw);
		}
	}

	public static byte[] mask(byte[] raw) {
		if (raw == null) {
			return null;
		}
		String text = new String(raw, StandardCharsets.UTF_8);
		String masked = mask(text);
		return masked == text ? raw : masked.getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Whether the text contains one of the sensitive words at all. Used to
	 * skip most data quickly.
	 */
	public static boolean containsSensitiveKey(String raw) {
		return raw != null && ANY_SENSITIVE.matcher(raw).find();
	}

	private static JsonNode readTree(String raw) {
		String trimmed = raw.trim();
		if (!(trimmed.startsWith("{") || trimmed.startsWith("["))) {
			return null;
		}
		try {
			JsonNode tree = MAPPER.readTree(trimmed);
			return tree != null && tree.isContainerNode() ? tree : null;
		} catch (JsonProcessingException e) {
			return null;
		}
	}

	/**
	 * Masks text and number values under sensitive keys, and key=value pairs
	 * in other text values. Returns whether anything changed.
	 */
	private static boolean maskNode(JsonNode node, boolean sensitive) {
		boolean changed = false;
		if (node.isObject()) {
			ObjectNode object = (ObjectNode) node;
			Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
			while (fields.hasNext()) {
				Map.Entry<String, JsonNode> field = fields.next();
				boolean sensitiveField = sensitive || SENSITIVE_KEY.matcher(field.getKey()).matches();
				JsonNode value = field.getValue();
				if (value.isContainerNode()) {
					changed |= maskNode(value, sensitiveField);
				} else {
					JsonNode masked = maskValue(value, sensitiveField);
					if (masked != value) {
						field.setValue(masked);
						changed = true;
					}
				}
			}
		} else if (node.isArray()) {
			ArrayNode array = (ArrayNode) node;
			for (int i = 0; i < array.size(); i++) {
				JsonNode value = array.get(i);
				if (value.isContainerNode()) {
					changed |= maskNode(value, sensitive);
				} else {
					JsonNode masked = maskValue(value, sensitive);
					if (masked != value) {
						array.set(i, masked);
						changed = true;
					}
				}
			}
		}
		return changed;
	}

	private static JsonNode maskValue(JsonNode value, boolean sensitive) {
		if (sensitive && (value.isNumber() || (value.isTextual() && !value.asText().isEmpty()))) {
			return TextNode.valueOf(MASK);
		}
		if (value.isTextual()) {
			String masked = maskKeyValues(value.asText());
			if (!masked.equals(value.asText())) {
				return TextNode.valueOf(masked);
			}
		}
		return value;
	}

	private static String maskKeyValues(String text) {
		Matcher key = KEY.matcher(text);
		Matcher value = VALUE.matcher(text);
		StringBuilder result = new StringBuilder();
		int done = 0;
		int position = 0;
		while (key.find(position)) {
			position = key.end();
			if (ANY_SENSITIVE.matcher(key.group()).find()
					&& value.region(position, text.length()).lookingAt()) {
				result.append(text, done, value.start(1)).append(MASK);
				done = value.end(1);
				position = done;
			}
		}
		if (done == 0) {
			return text;
		}
		return result.append(text, done, text.length()).toString();
	}
}
