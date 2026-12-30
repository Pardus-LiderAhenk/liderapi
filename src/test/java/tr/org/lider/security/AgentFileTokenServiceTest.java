package tr.org.lider.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.ObjectMapper;

import tr.org.lider.security.AgentFileGrant.Operation;

class AgentFileTokenServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");
	private static final String KEY = "SifrelemeAnahtari8SifrelemeAnahtari8";
	private static final String JWT = "JwtGizliDegeri7JwtGizliDegeri7";

	private static AgentFileTokenService service(String key, String jwt, Instant now) {
		return new AgentFileTokenService(key, jwt, Clock.fixed(now, ZoneOffset.UTC));
	}

	private static AgentFileTokenService service() {
		return service(KEY, JWT, NOW);
	}

	private static AgentFileGrant upload(long expiresAt) {
		return new AgentFileGrant("ahenk-1", 42L, Operation.UPLOAD, expiresAt);
	}

	@Test
	void validToken_givesItsGrant() {
		AgentFileGrant grant = upload(NOW.plus(Duration.ofDays(7)).getEpochSecond());

		assertEquals(grant, service().verify(service().issue(grant)).orElseThrow());
	}

	@Test
	void downloadToken_keepsItsOperation() {
		AgentFileGrant grant = new AgentFileGrant("ahenk-1", 42L, Operation.DOWNLOAD, NOW.getEpochSecond() + 60);

		assertEquals(Operation.DOWNLOAD, service().verify(service().issue(grant)).orElseThrow().operation());
	}

	@Test
	void changedPayload_isRefused() throws Exception {
		String token = service().issue(upload(NOW.getEpochSecond() + 60));
		String signature = token.substring(token.indexOf('.') + 1);
		String otherAgent = Base64.getUrlEncoder().withoutPadding().encodeToString(new ObjectMapper()
				.writeValueAsBytes(Map.of("a", "ahenk-2", "t", 42, "o", "UPLOAD", "e", NOW.getEpochSecond() + 60)));

		assertFalse(service().verify(otherAgent + "." + signature).isPresent());
	}

	@Test
	void changedSignature_isRefused() {
		String token = service().issue(upload(NOW.getEpochSecond() + 60));
		char last = token.charAt(token.length() - 1);

		assertFalse(service().verify(token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A')).isPresent());
	}

	@Test
	void expiredToken_isRefused() {
		String token = service().issue(upload(NOW.getEpochSecond() + 60));

		assertTrue(service(KEY, JWT, NOW.plusSeconds(60)).verify(token).isPresent());
		assertFalse(service(KEY, JWT, NOW.plusSeconds(61)).verify(token).isPresent());
	}

	@Test
	void tokenOfScheduledTask_doesNotExpire() {
		String token = service().issue(upload(0));

		assertTrue(service(KEY, JWT, NOW.plus(Duration.ofDays(400))).verify(token).orElseThrow().scheduled());
	}

	@Test
	void tokenOfAnotherInstallation_isRefused() {
		String token = service().issue(upload(0));

		assertFalse(service("BaskaAnahtar", "BaskaJwt", NOW).verify(token).isPresent());
	}

	@Test
	void tokenIssuedBeforeEncryptionKeyWasSet_isStillAccepted() {
		// an older lider.properties has only jwt.secret: scheduled tasks keep their tokens once the key is added
		String token = service("", JWT, NOW).issue(upload(0));

		assertTrue(service(KEY, JWT, NOW).verify(token).isPresent());
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "abc", "a.b", "a.b.c", "!!!.???", "eyJhIjoxfQ.", ".c2ln" })
	void malformedToken_isRefused(String token) {
		assertFalse(service().verify(token).isPresent());
	}

	@Test
	void tokenCarriesOnlyTheGrant() throws Exception {
		String token = service().issue(upload(0));
		String payload = new String(Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))),
				StandardCharsets.UTF_8);

		assertEquals(Map.of("a", "ahenk-1", "t", 42, "o", "UPLOAD", "e", 0), new ObjectMapper().readValue(payload, Map.class));
	}
}
