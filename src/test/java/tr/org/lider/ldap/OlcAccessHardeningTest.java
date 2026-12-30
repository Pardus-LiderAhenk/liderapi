package tr.org.lider.ldap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.directory.api.ldap.model.entry.Modification;
import org.apache.directory.api.ldap.model.entry.ModificationOperation;
import org.apache.directory.api.ldap.model.exception.LdapInvalidAttributeValueException;
import org.junit.jupiter.api.Test;

class OlcAccessHardeningTest {

    private static final String ADMIN_GROUP = "cn=adminGroups,ou=User,ou=Groups,dc=liderahenk,dc=org";
    private static final String GUARD = "to attrs=liderPrivilege,liderGroupType by group.exact=\"" + ADMIN_GROUP
            + "\" write by self read by * break";
    private static final String SELF_WRITABLE = "to attrs=cn,sn,telephoneNumber,mail,homePostalAddress,preferredLanguage by self write";
    private static final String SELF_READ = "to * by self read";

    /** olcAccess of a server installed with the 1.0 installer, as read from a real installation */
    private static final List<String> INSTALLED = indexed(Arrays.asList(
            "to attrs=userPassword,shadowLastChange by group.exact=\"" + ADMIN_GROUP + "\" write by anonymous auth by self write",
            "to dn.subtree=\"ou=Role,ou=Groups,dc=liderahenk,dc=org\" by dn.subtree=\"ou=Agents,dc=liderahenk,dc=org\" read by * break",
            "to dn.subtree=\"ou=Users,dc=liderahenk,dc=org\" by dn.subtree=\"ou=Agents,dc=liderahenk,dc=org\" read by * break",
            "to dn.subtree=\"ou=Users,dc=liderahenk,dc=org\" by group.exact=\"" + ADMIN_GROUP + "\" write by * break",
            "to dn.subtree=\"ou=Agents,dc=liderahenk,dc=org\" by group.exact=\"" + ADMIN_GROUP + "\" write by * break",
            "to dn.subtree=\"ou=Policies,ou=Groups,dc=liderahenk,dc=org\" by group.exact=\"" + ADMIN_GROUP + "\" write by * break",
            "to dn.subtree=\"ou=User,ou=Groups,dc=liderahenk,dc=org\" by group.exact=\"" + ADMIN_GROUP + "\" write by * break",
            "to dn.subtree=\"ou=Role,ou=Groups,dc=liderahenk,dc=org\" by group.exact=\"" + ADMIN_GROUP + "\" write by * break",
            "to dn.subtree=\"ou=Agent,ou=Groups,dc=liderahenk,dc=org\" by group.exact=\"" + ADMIN_GROUP + "\" write by * break",
            "to attrs=userPassword by self write by anonymous auth by * none",
            "to dn.base=\"dc=liderahenk,dc=org\" by * read by * break",
            "to dn.base=\"ou=Users,dc=liderahenk,dc=org\" by * read by * break",
            "to dn.base=\"ou=Agents,dc=liderahenk,dc=org\" by * read by * break",
            "to dn.base=\"ou=Policies,ou=Groups,dc=liderahenk,dc=org\" by * read by * break",
            "to dn.base=\"ou=Groups,dc=liderahenk,dc=org\" by * read by * break",
            "to dn.base=\"ou=User,ou=Groups,dc=liderahenk,dc=org\" by * read by * break",
            "to dn.base=\"ou=Agent,ou=Groups,dc=liderahenk,dc=org\" by * read by * break",
            "to dn.base=\"ou=Role,ou=Groups,dc=liderahenk,dc=org\" by * read by * break",
            "to * by self write"));

    @Test
    void installedRules_areMigrated() {
        List<Modification> plan = OlcAccessHardening.plan(INSTALLED, ADMIN_GROUP);

        assertEquals(Arrays.asList(
                "REMOVE {18}to * by self write",
                "ADD {1}" + GUARD,
                "ADD {19}" + SELF_WRITABLE,
                "ADD {20}" + SELF_READ), describe(plan));
    }

    @Test
    void migratedRules_matchTheNewInstallerTemplate() {
        List<String> migrated = rules(apply(INSTALLED, OlcAccessHardening.plan(INSTALLED, ADMIN_GROUP)));

        List<String> expected = new ArrayList<>(rules(INSTALLED.subList(0, 18)));
        expected.add(1, GUARD);
        expected.add(SELF_WRITABLE);
        expected.add(SELF_READ);
        assertEquals(expected, migrated);
    }

    @Test
    void hardenedRules_needNoChange() {
        List<String> hardened = apply(INSTALLED, OlcAccessHardening.plan(INSTALLED, ADMIN_GROUP));

        assertEquals(Collections.emptyList(), OlcAccessHardening.plan(hardened, ADMIN_GROUP));
    }

    @Test
    void customizedSelfWrite_isLeftAlone() {
        List<String> custom = new ArrayList<>(INSTALLED.subList(0, 18));
        custom.add("{18}to * by self write by users read");

        assertEquals(Collections.emptyList(), OlcAccessHardening.plan(custom, ADMIN_GROUP));
        assertEquals(Collections.singletonList("{18}to * by self write by users read"),
                OlcAccessHardening.unmanagedSelfWriteRules(custom));
    }

    @Test
    void vulnerableRuleTwice_bothAreRemoved() {
        List<String> twice = indexed(Arrays.asList(
                "to attrs=userPassword by self write by anonymous auth by * none",
                "to dn.base=\"dc=liderahenk,dc=org\" by * read by * break",
                "to * by self write",
                "to dn.base=\"ou=Users,dc=liderahenk,dc=org\" by * read by * break",
                "to * by self write"));

        assertEquals(Arrays.asList(
                "REMOVE {4}to * by self write",
                "REMOVE {2}to * by self write",
                "ADD {1}" + GUARD,
                "ADD {3}" + SELF_WRITABLE,
                "ADD {4}" + SELF_READ), describe(OlcAccessHardening.plan(twice, ADMIN_GROUP)));
        assertEquals(Arrays.asList(
                "to attrs=userPassword by self write by anonymous auth by * none",
                GUARD,
                "to dn.base=\"dc=liderahenk,dc=org\" by * read by * break",
                SELF_WRITABLE,
                SELF_READ,
                "to dn.base=\"ou=Users,dc=liderahenk,dc=org\" by * read by * break"),
                rules(apply(twice, OlcAccessHardening.plan(twice, ADMIN_GROUP))));
    }

    @Test
    void existingGuard_isNotAddedAgain() {
        List<String> withGuard = indexed(Arrays.asList(
                "to attrs=userPassword by self write by anonymous auth by * none",
                GUARD,
                "to * by self write"));

        assertEquals(Arrays.asList(
                "REMOVE {2}to * by self write",
                "ADD {2}" + SELF_WRITABLE,
                "ADD {3}" + SELF_READ), describe(OlcAccessHardening.plan(withGuard, ADMIN_GROUP)));
    }

    @Test
    void vulnerableRuleFirst_guardStaysInFront() {
        List<String> first = indexed(Arrays.asList("to * by self write", "to * by * read"));

        assertEquals(Arrays.asList(GUARD, SELF_WRITABLE, SELF_READ, "to * by * read"),
                rules(apply(first, OlcAccessHardening.plan(first, ADMIN_GROUP))));
    }

    @Test
    void extraWhitespace_isStillRecognized() {
        List<String> spaced = indexed(Arrays.asList("to attrs=userPassword by self write", "to  *  by self   write "));

        assertEquals("REMOVE {1}to  *  by self   write ", describe(OlcAccessHardening.plan(spaced, ADMIN_GROUP)).get(0));
    }

    @Test
    void noRules_needNoChange() {
        assertEquals(Collections.emptyList(), OlcAccessHardening.plan(null, ADMIN_GROUP));
        assertEquals(Collections.emptyList(), OlcAccessHardening.plan(Collections.emptyList(), ADMIN_GROUP));
        assertTrue(OlcAccessHardening.unmanagedSelfWriteRules(null).isEmpty());
    }

    private static List<String> indexed(List<String> rules) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            result.add("{" + i + "}" + rules.get(i));
        }
        return result;
    }

    private static final Pattern INDEX = Pattern.compile("^\\{(\\d+)\\}(.*)$", Pattern.DOTALL);

    private static List<String> rules(List<String> values) {
        return values.stream().map(v -> {
            Matcher m = INDEX.matcher(v);
            return m.matches() ? m.group(2) : v;
        }).collect(Collectors.toList());
    }

    /** applies modifications the way slapd treats ordered values: by index, re-numbering after each change */
    private static List<String> apply(List<String> values, List<Modification> modifications) {
        List<String> current = new ArrayList<>(rules(values));
        for (Modification modification : modifications) {
            Matcher m = INDEX.matcher(value(modification));
            assertTrue(m.matches(), "modification value must carry an index");
            int index = Integer.parseInt(m.group(1));
            if (modification.getOperation() == ModificationOperation.REMOVE_ATTRIBUTE) {
                assertEquals(current.get(index), m.group(2), "removed value must be the one at its index");
                current.remove(index);
            } else {
                current.add(Math.min(index, current.size()), m.group(2));
            }
        }
        return indexed(current);
    }

    private static String value(Modification modification) {
        try {
            return modification.getAttribute().getString();
        } catch (LdapInvalidAttributeValueException e) {
            throw new AssertionError(e);
        }
    }

    private static List<String> describe(List<Modification> modifications) {
        return modifications.stream().map(m -> {
            assertEquals("olcAccess", m.getAttribute().getUpId());
            String operation = m.getOperation() == ModificationOperation.REMOVE_ATTRIBUTE ? "REMOVE" : "ADD";
            assertTrue(m.getOperation() == ModificationOperation.REMOVE_ATTRIBUTE
                    || m.getOperation() == ModificationOperation.ADD_ATTRIBUTE);
            return operation + " " + value(m);
        }).collect(Collectors.toList());
    }
}
