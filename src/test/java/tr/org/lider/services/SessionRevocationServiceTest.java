package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import javax.cache.Cache;
import javax.cache.CacheManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.cache.EhCacheConfig;
import tr.org.lider.security.JwtProvider;
import tr.org.lider.security.User;

class SessionRevocationServiceTest {

	private final CacheManager cacheManager = new EhCacheConfig().getCacheManager();

	@AfterEach
	void closeCache() {
		cacheManager.close();
	}

	@Test
	void removesOnlyTheSessionsOfTheUser() {
		JwtProvider jwtProvider = new JwtProvider();
		ReflectionTestUtils.setField(jwtProvider, "jwtSecret", "dGVzdHNlY3JldA".repeat(10));
		ReflectionTestUtils.setField(jwtProvider, "jwtExpiration", 600);
		RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
		Cache<String, String> cache = cacheManager.getCache("userCache");
		String other = token(jwtProvider, "bob");
		for (String key : List.of(token(jwtProvider, "alice"), token(jwtProvider, "Alice"), "password_alice", "password_Alice",
				other, "password_bob")) {
			cache.put(key, "x");
		}

		new SessionRevocationService(cacheManager, jwtProvider, refreshTokenService).revokeAll("alice");

		Set<String> left = new TreeSet<>();
		cache.forEach(entry -> left.add(entry.getKey()));
		assertEquals(new TreeSet<>(Set.of(other, "password_bob")), left);
		verify(refreshTokenService).deleteAllRefreshTokensForUser("alice");
	}

	private static String token(JwtProvider jwtProvider, String username) {
		User user = new User(username, "x", username, "surname", "dn", List.of(), null);
		return jwtProvider.generateJwtToken(new UsernamePasswordAuthenticationToken(user, null));
	}
}
