package tr.org.lider.services;

import java.util.ArrayList;
import java.util.List;

import javax.cache.Cache;
import javax.cache.CacheManager;

import org.springframework.stereotype.Service;

import tr.org.lider.security.JwtProvider;

/**
 * Ends every session of a user after a password change, so that a stolen token does not outlive it.
 */
@Service
public class SessionRevocationService {

	private static final String PASSWORD_KEY_PREFIX = "password_";

	private final CacheManager cacheManager;
	private final JwtProvider jwtProvider;
	private final RefreshTokenService refreshTokenService;

	public SessionRevocationService(CacheManager cacheManager, JwtProvider jwtProvider,
			RefreshTokenService refreshTokenService) {
		this.cacheManager = cacheManager;
		this.jwtProvider = jwtProvider;
		this.refreshTokenService = refreshTokenService;
	}

	public void revokeAll(String username) {
		Cache<String, String> cache = cacheManager.getCache("userCache");
		if (cache != null) {
			List<String> keys = new ArrayList<>();
			cache.forEach(entry -> {
				if (belongsTo(entry.getKey(), username)) {
					keys.add(entry.getKey());
				}
			});
			keys.forEach(cache::remove);
		}
		refreshTokenService.deleteAllRefreshTokensForUser(username);
	}

	/** Names are compared without case: LDAP accepts a uid in any case and the token keeps it as typed. */
	private boolean belongsTo(String key, String username) {
		if (key.startsWith(PASSWORD_KEY_PREFIX)) {
			return key.substring(PASSWORD_KEY_PREFIX.length()).equalsIgnoreCase(username);
		}
		try {
			return username.equalsIgnoreCase(jwtProvider.getUserNameFromJwtToken(key));
		} catch (RuntimeException e) {
			// An expired token is refused anyway
			return false;
		}
	}
}
