package tr.org.lider;

import java.util.List;
import java.util.Locale;
import java.util.Properties;

import jakarta.annotation.PostConstruct;

import org.apache.directory.api.ldap.model.exception.LdapException;
import org.apache.directory.api.ldap.model.message.SearchScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.event.EventListener;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.security.CustomPasswordEncoder;
import tr.org.lider.services.ConfigurationService;

@SpringBootApplication
@EnableJpaRepositories(basePackages = {"tr.org.lider"})
@EntityScan(basePackages = {"tr.org.lider"})
@ComponentScan(basePackages = {"tr.org.lider"})
@EnableCaching
public class Lider2Application extends SpringBootServletInitializer {

	Logger logger = LoggerFactory.getLogger(this.getClass());
	
	@Autowired
	private LDAPServiceImpl ldapService;

	@Autowired
	private CustomPasswordEncoder encoder;

	@Autowired
	private ConfigurationService configurationService;
	
	@Value("${lider.url}")
	private String liderURL;
	
	@Override
	protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
		return application.sources(Lider2Application.class)
				.sources(Lider2Application.class)
				.properties(getProperties());
	}

	public static void main(String[] args) {
		new SpringApplicationBuilder(Lider2Application.class)
		.sources(Lider2Application.class)
		.properties(getProperties())
		.run(args);
	}


	static Properties getProperties() {
		Properties props = new Properties();
		props.put("spring.config.location","file:/etc/lider/lider.properties");
		return props;
	}
	
	@SuppressWarnings("rawtypes")
//	@Bean
//    public FilterRegistrationBean simpleCorsFilter() {
//        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
//        CorsConfiguration config = new CorsConfiguration();
//        config.setAllowCredentials(true);
//        // * URL below needs to match the Vue client URL and port *
//        config.setAllowedOrigins(Collections.singletonList(liderURL));
//        config.setAllowedMethods(Collections.singletonList("*"));
//        config.setAllowedHeaders(Collections.singletonList("*"));
//        source.registerCorsConfiguration("/**", config);
//        FilterRegistrationBean bean = new FilterRegistrationBean<>(new CorsFilter(source));
//        bean.setOrder(Ordered.HIGHEST_PRECEDENCE);
//        return bean;
//    }
	
	@PostConstruct
	public void init() {
		// passwords of liderConfigParams written by older versions are encrypted once
		configurationService.migrateSecrets();
		String filter = "(&(objectClass=pardusAccount)(objectClass=pardusLider)(objectClass=inetOrgPerson))";
		List<LdapEntry> ldapEntries;
		try {
			ldapEntries = ldapService.findSubEntries(filter,
					new String[] { "*" }, SearchScope.SUBTREE);
			for (LdapEntry user : ldapEntries) {
				if(!user.getUserPassword().startsWith("{ARGON2}")) {
					logger.info(user.getDistinguishedName() + " password will be updated to Argon2");
					user.setUserPassword(encoder.encode(user.getUserPassword()));
					ldapService.updateEntry(user.getDistinguishedName(), "userPassword", "{ARGON2}" + user.getUserPassword());
					logger.info(user.getDistinguishedName() + " password is updated");
				}
			}
		} catch (LdapException e) {
			logger.error(e.getLocalizedMessage());
		}
	}

	/**
	 * lider.url is the address of the password reset e-mail and of the file transfer of ahenk 2.1.0: over HTTP
	 * what goes there crosses the network readable (ZA-26122216004).
	 */
	@EventListener(ApplicationReadyEvent.class)
	public void warnAboutPlainHttpUrl() {
		if (liderURL != null && liderURL.trim().toLowerCase(Locale.ROOT).startsWith("http://")) {
			logger.warn("lider.url is an HTTP address ({}): passwords and file tokens sent there cross the network "
					+ "readable. Move the web interface to HTTPS with lider-guvenlik-yukseltme.sh web-tls "
					+ "(ZA-26122216004).", liderURL.trim());
		}
	}

}
