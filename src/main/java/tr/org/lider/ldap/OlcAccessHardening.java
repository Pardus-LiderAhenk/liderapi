package tr.org.lider.ldap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.directory.api.ldap.model.entry.DefaultModification;
import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.entry.ModificationOperation;

/**
 * Computes the change that replaces the "to * by self write" rule written by older
 * installers. That rule let every user write any attribute of their own entry,
 * including liderPrivilege and uidNumber.
 *
 * Only a rule whose text is exactly "to * by self write" is replaced. It is replaced in
 * place by a whitelist of the profile and language attributes and a self read rule, and a guard for
 * the role attributes is put in front of the subtree rules the console delegates at {3}.
 */
public final class OlcAccessHardening {

	public static final String ATTRIBUTE = "olcAccess";

	static final String SELF_WRITABLE = "to attrs=cn,sn,telephoneNumber,mail,homePostalAddress,preferredLanguage by self write";
	static final String SELF_READ = "to * by self read";

	private static final Pattern INDEXED = Pattern.compile("^\\{(\\d+)\\}(.*)$", Pattern.DOTALL);
	private static final Pattern BLANKET_SELF_WRITE = Pattern.compile("\\s*to\\s+\\*\\s+by\\s+self\\s+write\\s*");
	private static final Pattern ANY_SELF_WRITE = Pattern.compile("\\s*to\\s+\\*\\s+by\\s+self\\s+write\\b.*", Pattern.DOTALL);

	private OlcAccessHardening() {
	}

	static String roleGuard(String adminGroupDn) {
		return "to attrs=liderPrivilege,liderGroupType by group.exact=\"" + adminGroupDn
				+ "\" write by self read by * break";
	}

	/**
	 * @param olcAccess   olcAccess values of the database, as the server returns them
	 * @param adminGroupDn group whose members may change roles
	 * @return modifications to send in one modify request, empty when nothing has to change
	 */
	public static List<Modification> plan(List<String> olcAccess, String adminGroupDn) {
		List<String> rules = ruleTexts(olcAccess);
		List<Integer> vulnerable = new ArrayList<>();
		for (int i = 0; i < rules.size(); i++) {
			if (BLANKET_SELF_WRITE.matcher(rules.get(i)).matches()) {
				vulnerable.add(i);
			}
		}
		if (vulnerable.isEmpty()) {
			return Collections.emptyList();
		}

		List<Modification> modifications = new ArrayList<>();
		// highest index first, so the indexes of the values still to remove do not move
		for (int i = vulnerable.size() - 1; i >= 0; i--) {
			int position = vulnerable.get(i);
			modifications.add(modification(ModificationOperation.REMOVE_ATTRIBUTE, "{" + position + "}" + rules.get(position)));
		}

		// rules after the first blanket rule were never reached, the replacement goes where it was
		int first = vulnerable.get(0);
		String guard = roleGuard(adminGroupDn);
		boolean guarded = false;
		for (int i = 0; i < first; i++) {
			guarded |= normalize(rules.get(i)).equals(guard);
		}
		if (!guarded) {
			modifications.add(modification(ModificationOperation.ADD_ATTRIBUTE, "{" + Math.min(1, first) + "}" + guard));
			first++;
		}
		modifications.add(modification(ModificationOperation.ADD_ATTRIBUTE, "{" + first + "}" + SELF_WRITABLE));
		modifications.add(modification(ModificationOperation.ADD_ATTRIBUTE, "{" + (first + 1) + "}" + SELF_READ));
		return modifications;
	}

	/**
	 * @return rules that give users write access to their whole entry but were changed by an
	 *         administrator, so they are not replaced automatically
	 */
	public static List<String> unmanagedSelfWriteRules(List<String> olcAccess) {
		List<String> result = new ArrayList<>();
		if (olcAccess == null) {
			return result;
		}
		for (String value : olcAccess) {
			String rule = ruleText(value);
			if (ANY_SELF_WRITE.matcher(rule).matches() && !BLANKET_SELF_WRITE.matcher(rule).matches()) {
				result.add(value);
			}
		}
		return result;
	}

	/** rule texts without their {n} prefix, in the order of their index */
	private static List<String> ruleTexts(List<String> olcAccess) {
		List<String> rules = new ArrayList<>();
		if (olcAccess == null) {
			return rules;
		}
		List<String> sorted = new ArrayList<>(olcAccess);
		sorted.sort((a, b) -> Integer.compare(index(a, Integer.MAX_VALUE), index(b, Integer.MAX_VALUE)));
		for (String value : sorted) {
			rules.add(ruleText(value));
		}
		return rules;
	}

	private static int index(String value, int otherwise) {
		Matcher matcher = INDEXED.matcher(value);
		return matcher.matches() ? Integer.parseInt(matcher.group(1)) : otherwise;
	}

	private static String ruleText(String value) {
		Matcher matcher = INDEXED.matcher(value);
		return matcher.matches() ? matcher.group(2) : value;
	}

	private static String normalize(String rule) {
		return rule.trim().replaceAll("\\s+", " ");
	}

	private static Modification modification(ModificationOperation operation, String value) {
		return new DefaultModification(operation, ATTRIBUTE, value);
	}
}
