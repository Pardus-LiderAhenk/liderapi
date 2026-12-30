package tr.org.lider.services;

import java.util.ArrayList;
import java.util.List;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.entities.AgentPropertyImpl;
import tr.org.lider.repositories.AgentRepository;

/** The agentVersion an agent reported to Lider, and what it can do by it. */
final class AgentVersions {

	private AgentVersions() {
	}

	/** agentVersion the agent reported, null when it is not known */
	static String of(AgentRepository agentRepository, String agentUid) {
		List<AgentImpl> agents = agentRepository.findByJid(agentUid);
		if (agents == null || agents.isEmpty() || agents.get(0).getProperties() == null) {
			return null;
		}
		for (AgentPropertyImpl property : agents.get(0).getProperties()) {
			if ("agentVersion".equals(property.getPropertyName())) {
				return property.getPropertyValue();
			}
		}
		return null;
	}

	/**
	 * True when the leading numbers of version ("2.1.0~lab8" is 2.1.0) are at
	 * least those of since; a version without numbers, or with one of more
	 * than nine digits, is not.
	 */
	static boolean isAtLeast(String version, List<Integer> since) {
		if (version == null) {
			return false;
		}
		List<Integer> parts = new ArrayList<>();
		for (String part : version.trim().split("\\.")) {
			int end = 0;
			while (end < part.length() && Character.isDigit(part.charAt(end))) {
				end++;
			}
			if (end == 0 || end > 9) {
				break;
			}
			parts.add(Integer.parseInt(part.substring(0, end)));
			if (end < part.length()) {
				break;
			}
		}
		if (parts.isEmpty()) {
			return false;
		}
		for (int i = 0; i < since.size(); i++) {
			int part = i < parts.size() ? parts.get(i) : 0;
			if (part != since.get(i)) {
				return part > since.get(i);
			}
		}
		return true;
	}
}
