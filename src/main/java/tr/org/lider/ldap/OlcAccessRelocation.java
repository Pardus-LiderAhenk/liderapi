package tr.org.lider.ldap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;

import org.apache.directory.api.ldap.model.entry.DefaultModification;
import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.entry.ModificationOperation;

/**
 * Computes how the access rules delegated on the console follow an entry that was moved or deleted.
 *
 * Only rules in the form the console writes are changed:
 * to dn.subtree|dn.base="folder" by group.exact="group" read|write by * break
 * All modifications are meant for one modify request, so either all of them apply or none.
 */
public final class OlcAccessRelocation {

	private static final Pattern DELEGATED = Pattern.compile("\\{(\\d+)\\}to (dn\\.base|dn\\.subtree)=\"([^\"]*)\""
			+ " by (dn|dn\\.one|group\\.exact)=\"([^\"]*)\" (read|write|none) by \\* break\\s*");
	/** behind the rules of the installer that guard passwords and roles */
	private static final String POSITION = "{3}";

	private OlcAccessRelocation() {
	}

	/**
	 * @param olcAccess values of the database, as the server returns them
	 * @param oldDn     DN before the move
	 * @param newDn     DN after the move
	 * @param treeDn    root folder of the tree, which everybody may read
	 */
	public static List<Modification> afterMove(List<String> olcAccess, LdapName oldDn, LdapName newDn, LdapName treeDn) {
		return oldDn.equals(newDn) ? Collections.emptyList() : plan(olcAccess, oldDn, newDn, treeDn);
	}

	public static List<Modification> afterDelete(List<String> olcAccess, LdapName deletedDn, LdapName treeDn) {
		return plan(olcAccess, deletedDn, null, treeDn);
	}

	private static List<Modification> plan(List<String> olcAccess, LdapName oldDn, LdapName newDn, LdapName treeDn) {
		List<Rule> remaining = new ArrayList<>();
		List<Rule> removed = new ArrayList<>();
		for (Rule rule : parse(olcAccess)) {
			boolean affected = isUnderOrEqual(rule.access, oldDn) || isUnderOrEqual(rule.assigned, oldDn);
			(affected ? removed : remaining).add(rule);
		}

		List<Rule> added = new ArrayList<>();
		if (newDn != null) {
			for (Rule rule : removed) {
				Rule moved = rule.with(relocate(rule.access, oldDn, newDn), relocate(rule.assigned, oldDn, newDn));
				if (!isCovered(moved, remaining)) {
					added.add(moved);
				}
			}
			// the group has to see the folders above to reach the moved one
			for (Rule rule : new ArrayList<>(added)) {
				if (isUnderOrEqual(rule.access, newDn)) {
					for (LdapName parent : foldersBetween(newDn, treeDn)) {
						Rule read = new Rule(-1, null, "dn.base", parent, rule.assignedType, rule.assigned, "read");
						if (!isCovered(read, remaining) && !isCovered(read, added)) {
							added.add(read);
						}
					}
				}
			}
		}

		// the folders above the old place no longer need to be visible to a group without a rule below them
		for (LdapName parent : foldersBetween(oldDn, treeDn)) {
			for (Rule rule : new ArrayList<>(remaining)) {
				if (rule.type.equals("dn.base") && rule.right.equals("read") && rule.access.equals(parent)
						&& removed.stream().anyMatch(r -> r.assigned.equals(rule.assigned) && isUnderOrEqual(r.access, oldDn))
						&& !hasRuleBelow(rule, remaining) && !hasRuleBelow(rule, added)) {
					remaining.remove(rule);
					removed.add(rule);
				}
			}
		}

		List<Modification> modifications = new ArrayList<>();
		// highest index first, so the indexes of the values still to remove do not move
		removed.sort((a, b) -> Integer.compare(b.index, a.index));
		for (Rule rule : removed) {
			modifications.add(modification(ModificationOperation.REMOVE_ATTRIBUTE, rule.value));
		}
		// every value goes to the same position, so the last one first keeps their order
		Set<String> texts = new HashSet<>();
		for (int i = added.size() - 1; i >= 0; i--) {
			String text = added.get(i).text();
			if (texts.add(text)) {
				modifications.add(modification(ModificationOperation.ADD_ATTRIBUTE, POSITION + text));
			}
		}
		return modifications;
	}

	/** compares names, not text: LDAP ignores case and spaces around the separators */
	static boolean isUnderOrEqual(LdapName dn, LdapName folder) {
		return dn.startsWith(folder);
	}

	private static LdapName relocate(LdapName dn, LdapName oldDn, LdapName newDn) {
		if (!isUnderOrEqual(dn, oldDn)) {
			return dn;
		}
		LdapName result = new LdapName(newDn.getRdns());
		result.addAll(dn.getRdns().subList(oldDn.size(), dn.size()));
		return result;
	}

	/** folders above dn and below the root of the tree, the deepest first */
	private static List<LdapName> foldersBetween(LdapName dn, LdapName treeDn) {
		List<LdapName> folders = new ArrayList<>();
		for (int size = dn.size() - 1; size > treeDn.size(); size--) {
			folders.add((LdapName) dn.getPrefix(size));
		}
		return folders;
	}

	/** true when one of the rules already gives the same group at least this right */
	private static boolean isCovered(Rule rule, List<Rule> rules) {
		if (rule.right.equals("none")) {
			return false;
		}
		for (Rule other : rules) {
			boolean applies = other.type.equals("dn.subtree") ? isUnderOrEqual(rule.access, other.access)
					: rule.type.equals("dn.base") && rule.access.equals(other.access);
			if (applies && other.assigned.equals(rule.assigned) && other.assignedType.equals(rule.assignedType)
					&& (other.right.equals("write") || other.right.equals(rule.right))) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasRuleBelow(Rule rule, List<Rule> rules) {
		return rules.stream().anyMatch(other -> other.assigned.equals(rule.assigned)
				&& other.access.size() > rule.access.size() && isUnderOrEqual(other.access, rule.access));
	}

	private static List<Rule> parse(List<String> olcAccess) {
		List<Rule> rules = new ArrayList<>();
		for (String value : olcAccess) {
			Matcher matcher = DELEGATED.matcher(value);
			if (matcher.matches()) {
				try {
					rules.add(new Rule(Integer.parseInt(matcher.group(1)), value, matcher.group(2),
							new LdapName(matcher.group(3)), matcher.group(4), new LdapName(matcher.group(5)), matcher.group(6)));
				} catch (InvalidNameException e) {
					// not a rule of the console
				}
			}
		}
		rules.sort((a, b) -> Integer.compare(a.index, b.index));
		return rules;
	}

	private static Modification modification(ModificationOperation operation, String value) {
		return new DefaultModification(operation, OlcAccessHardening.ATTRIBUTE, value);
	}

	private static final class Rule {
		private final int index;
		/** as the server returned it, null for a new rule */
		private final String value;
		private final String type;
		private final LdapName access;
		private final String assignedType;
		private final LdapName assigned;
		private final String right;

		private Rule(int index, String value, String type, LdapName access, String assignedType, LdapName assigned, String right) {
			this.index = index;
			this.value = value;
			this.type = type;
			this.access = access;
			this.assignedType = assignedType;
			this.assigned = assigned;
			this.right = right;
		}

		private Rule with(LdapName newAccess, LdapName newAssigned) {
			return new Rule(-1, null, type, newAccess, assignedType, newAssigned, right);
		}

		private String text() {
			return "to " + type + "=\"" + access + "\" by " + assignedType + "=\"" + assigned + "\" " + right + " by * break";
		}
	}
}
