package tr.org.lider.ldap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import javax.naming.ldap.LdapName;

import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.entry.ModificationOperation;
import org.junit.jupiter.api.Test;

/** Access rules delegated on the console follow a moved entry and go away with a deleted one */
class OlcAccessRelocationTest {

	private static final String AGENTS = "ou=Agents,dc=liderahenk,dc=org";
	private static final String GROUPS = "ou=User,ou=Groups,dc=liderahenk,dc=org";
	private static final String ADMINS = "cn=adminGroups," + GROUPS;
	private static final String LAB_OPS = "cn=lab," + GROUPS;
	private static final String OTHER = "cn=other," + GROUPS;

	private static final String PASSWORDS = "to attrs=userPassword by self write by anonymous auth";
	private static final String GUARD = "to attrs=liderPrivilege,liderGroupType by group.exact=\"" + ADMINS + "\" write by self read by * break";
	private static final String AGENTS_READ_ROLES = "to dn.subtree=\"ou=Role,ou=Groups,dc=liderahenk,dc=org\" by dn.subtree=\"" + AGENTS + "\" read by * break";
	private static final String ADMIN_AGENTS = rule("dn.subtree", AGENTS, ADMINS, "write");
	private static final String BASE = "to dn.base=\"" + AGENTS + "\" by * read by * break";

	private static String rule(String type, String access, String group, String right) {
		return "to " + type + "=\"" + access + "\" by group.exact=\"" + group + "\" " + right + " by * break";
	}

	/** the rules of the installer around the delegated ones */
	private static List<String> server(String... delegated) {
		List<String> rules = new ArrayList<>(List.of(PASSWORDS, GUARD, AGENTS_READ_ROLES));
		rules.addAll(List.of(delegated));
		rules.addAll(List.of(ADMIN_AGENTS, BASE));
		return rules;
	}

	private static List<String> indexed(List<String> rules) {
		List<String> values = new ArrayList<>();
		for (int i = 0; i < rules.size(); i++) {
			values.add("{" + i + "}" + rules.get(i));
		}
		return values;
	}

	/** what the server does with ordered values: each change renumbers the rest */
	private static List<String> apply(List<String> rules, List<Modification> modifications) throws Exception {
		List<String> result = new ArrayList<>(rules);
		for (Modification modification : modifications) {
			String value = modification.getAttribute().getString();
			int end = value.indexOf('}');
			int index = Integer.parseInt(value.substring(1, end));
			if (modification.getOperation() == ModificationOperation.REMOVE_ATTRIBUTE) {
				assertEquals(value.substring(end + 1), result.remove(index));
			} else {
				result.add(Math.min(index, result.size()), value.substring(end + 1));
			}
		}
		return result;
	}

	private static List<String> move(List<String> rules, String from, String to, String tree) throws Exception {
		return apply(rules, OlcAccessRelocation.afterMove(indexed(rules), new LdapName(from), new LdapName(to), new LdapName(tree)));
	}

	private static List<String> delete(List<String> rules, String dn, String tree) throws Exception {
		return apply(rules, OlcAccessRelocation.afterDelete(indexed(rules), new LdapName(dn), new LdapName(tree)));
	}

	@Test
	void movedFolder_keepsItsRulesAndOrder_andTheParentsFollow() throws Exception {
		List<String> before = server(
				rule("dn.subtree", "ou=Room,ou=Lab,ou=Izmir," + AGENTS, LAB_OPS, "write"),
				rule("dn.subtree", "ou=Lab,ou=Izmir," + AGENTS, LAB_OPS, "read"),
				rule("dn.base", "ou=Izmir," + AGENTS, LAB_OPS, "read"),
				rule("dn.base", "ou=Izmir," + AGENTS, OTHER, "read"));

		assertEquals(server(
				rule("dn.subtree", "ou=Room,ou=Lab,ou=Ankara," + AGENTS, LAB_OPS, "write"),
				rule("dn.subtree", "ou=Lab,ou=Ankara," + AGENTS, LAB_OPS, "read"),
				rule("dn.base", "ou=Ankara," + AGENTS, LAB_OPS, "read"),
				rule("dn.base", "ou=Izmir," + AGENTS, OTHER, "read")),
				move(before, "ou=Lab,ou=Izmir," + AGENTS, "ou=Lab,ou=Ankara," + AGENTS, AGENTS));
	}

	@Test
	void oldParent_staysVisibleWhileAnotherRuleNeedsIt() throws Exception {
		List<String> before = server(
				rule("dn.subtree", "ou=Lab,ou=Izmir," + AGENTS, LAB_OPS, "write"),
				rule("dn.subtree", "ou=Office,ou=Izmir," + AGENTS, LAB_OPS, "write"),
				rule("dn.base", "ou=Izmir," + AGENTS, LAB_OPS, "read"));

		assertTrue(move(before, "ou=Lab,ou=Izmir," + AGENTS, "ou=Lab," + AGENTS, AGENTS)
				.contains(rule("dn.base", "ou=Izmir," + AGENTS, LAB_OPS, "read")));
	}

	@Test
	void ruleCoveredByTheNewParent_isNotAdded() throws Exception {
		String parent = rule("dn.subtree", "ou=Ankara," + AGENTS, LAB_OPS, "write");

		assertEquals(server(parent), move(server(rule("dn.subtree", "ou=Lab," + AGENTS, LAB_OPS, "read"), parent),
				"ou=Lab," + AGENTS, "ou=Lab,ou=Ankara," + AGENTS, AGENTS));
	}

	@Test
	void movedUserGroup_keepsItsRules() throws Exception {
		String moved = "cn=lab,ou=Ops," + GROUPS;

		assertEquals(server(rule("dn.subtree", "ou=Lab," + AGENTS, moved, "write")),
				move(server(rule("dn.subtree", "ou=Lab," + AGENTS, LAB_OPS, "write")), LAB_OPS, moved, GROUPS));
	}

	@Test
	void movedFolderOfUserGroups_updatesTheGroupsBelowIt() throws Exception {
		assertEquals(server(rule("dn.subtree", "ou=Lab," + AGENTS, "cn=lab,ou=Ops,ou=New," + GROUPS, "write")),
				move(server(rule("dn.subtree", "ou=Lab," + AGENTS, "cn=lab,ou=Ops," + GROUPS, "write")),
						"ou=Ops," + GROUPS, "ou=Ops,ou=New," + GROUPS, GROUPS));
	}

	@Test
	void deletedFolder_losesOnlyItsOwnRules() throws Exception {
		String similar = rule("dn.subtree", "ou=Big Lab," + AGENTS, OTHER, "write");

		assertEquals(server(similar), delete(server(
				rule("dn.subtree", "ou=Lab,ou=Izmir," + AGENTS, LAB_OPS, "write"),
				similar,
				rule("dn.base", "ou=Izmir," + AGENTS, LAB_OPS, "read")), "OU=lab, ou=Izmir," + AGENTS, AGENTS));
	}

	@Test
	void deletedGroup_losesItsRules() throws Exception {
		String other = rule("dn.subtree", "ou=Lab," + AGENTS, OTHER, "read");

		assertEquals(server(other), delete(server(rule("dn.subtree", "ou=Lab," + AGENTS, LAB_OPS, "write"), other), LAB_OPS, GROUPS));
	}

	@Test
	void entryWithoutRules_changesNothing() throws Exception {
		assertTrue(OlcAccessRelocation.afterMove(indexed(server()), new LdapName("ou=Lab," + AGENTS),
				new LdapName("ou=Lab,ou=Ankara," + AGENTS), new LdapName(AGENTS)).isEmpty());
	}
}
