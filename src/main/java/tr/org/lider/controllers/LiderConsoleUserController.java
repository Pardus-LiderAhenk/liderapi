package tr.org.lider.controllers;

import java.util.List;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;

import org.apache.directory.api.ldap.model.exception.LdapException;
import org.apache.directory.api.ldap.model.message.SearchScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PutMapping;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import tr.org.lider.constant.RoleConstants;
import tr.org.lider.entities.OperationType;
import tr.org.lider.ldap.LDAPServiceImpl;
import tr.org.lider.ldap.LdapEntry;
import tr.org.lider.ldap.LdapFilterUtils;
import tr.org.lider.security.CustomPasswordEncoder;
import tr.org.lider.security.User;
import tr.org.lider.services.AuthenticationService;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.OperationLogService;
import tr.org.lider.services.SessionRevocationService;

/**
 * 
 * Return lider console user profile, update profile and update password
 * @author <a href="mailto:tuncay.colak@tubitak.gov.tr">Tuncay ÇOLAK</a>
 *
 */

@Secured({RoleConstants.ROLE_ADMIN, RoleConstants.ROLE_USER })
@RestController
@RequestMapping("/api/lider-console")
@Tag(name = "console-user", description = "Console User Rest Service")
public class LiderConsoleUserController {
	
	Logger logger = LoggerFactory.getLogger(LiderConsoleUserController.class);
	
	@Autowired
	private LDAPServiceImpl ldapService;
	
	@Autowired
	private ConfigurationService configurationService;
	
	@Autowired
	private OperationLogService operationLogService; 
	
	@Autowired
	private CustomPasswordEncoder customPasswordEncoder;
	
	@Autowired
	private CustomPasswordEncoder encoder;

	@Autowired
	private SessionRevocationService sessionRevocationService;
	
//	return lider console profile from ldap
	
	@Operation(summary = "Gets profile info", description = "", tags = { "console-user" })
	@ApiResponses(value = { 
			  @ApiResponse(responseCode = "200", description = "Return profile info"),
			  @ApiResponse(responseCode = "417", description = "Could not get profil info. Unexpected error occured", 
			    content = @Content(schema = @Schema(implementation = String.class))) })
	@PostMapping(value = "/profile")
	public ResponseEntity<LdapEntry>  getLiderConsoleUser(Authentication authentication) {
		String globalUserOu = configurationService.getUserLdapBaseDn();
		LdapEntry liderConsoleUser = null;
		String uid = authentication.getName();
		try {
			String filter="(&(uid="+ LdapFilterUtils.escape(uid) +"))";
			List<LdapEntry> usersEntrylist = ldapService.findSubEntries(globalUserOu, filter,new String[] { "*" }, SearchScope.SUBTREE);
			if(usersEntrylist.size()>0)
			liderConsoleUser = usersEntrylist.get(usersEntrylist.size()-1);
			
		} catch (LdapException e) {
			e.printStackTrace();
		}
		return ResponseEntity
				.status(HttpStatus.OK)
				.body(liderConsoleUser);
	}
	
	/**
	 * Changes the password of the logged in user. The current password is checked here: a stolen session
	 * token must not be enough to take the account over. An admin resets the password of another user with
	 * /api/lider/user/update-user-password.
	 */
	@Operation(summary = "Change own password", description = "", tags = { "console-user" })
	@ApiResponses(value = { 
			  @ApiResponse(responseCode = "200", description = "Password changed, all sessions of the user are closed"),
			  @ApiResponse(responseCode = "400", description = "New password is missing"),
			  @ApiResponse(responseCode = "403", description = "Current password is wrong or the entry is not of the user"),
			  @ApiResponse(responseCode = "417", description = " Unexpected error occured", 
			    content = @Content(schema = @Schema(implementation = String.class))) })
	@PostMapping(value = "/update-password",produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<Boolean> updateLiderConsoleUserPassword(@RequestBody PasswordChange request) {
		User currentUser = AuthenticationService.getUser();
		if (!isSameDn(request.distinguishedName(), currentUser.getDn())) {
			logger.warn("Password change denied. User: {} Target DN: {}", currentUser.getUsername(), request.distinguishedName());
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(false);
		}
		if (request.userPassword() == null || request.userPassword().isBlank()) {
			return ResponseEntity.badRequest().body(false);
		}
		if (!isCurrentPassword(request.currentPassword())) {
			logger.warn("Password change denied, current password is wrong. User: {}", currentUser.getUsername());
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(false);
		}
		try {
			ldapService.updateEntry(currentUser.getDn(), "userPassword", "{ARGON2}" + customPasswordEncoder.encode(request.userPassword()));
		} catch (LdapException e) {
			logger.error("Could not change password of {}", currentUser.getDn(), e);
			return ResponseEntity.status(HttpStatus.EXPECTATION_FAILED).body(false);
		}
		operationLogService.saveOperationLog(OperationType.CHANGE_PASSWORD,"Lider Arayüz kullanıcı parolası güncellendi.",null);
		sessionRevocationService.revokeAll(currentUser.getUsername());
		return ResponseEntity.ok(true);
	}

	public record PasswordChange(String distinguishedName, String currentPassword, String userPassword) {}

	public record ProfileUpdate(String distinguishedName, String cn, String sn, String telephoneNumber, String mail,
			String homePostalAddress, String currentPassword) {}
	
//	updated profile of lider console
	@Operation(summary = "Update console user profile", description = "", tags = { "console-user" })
	@ApiResponses(value = { 
			  @ApiResponse(responseCode = "200", description = "Updated console user profile"),
			  @ApiResponse(responseCode = "417", description = "Could not update console user profile. Unexpected error occured", 
			    content = @Content(schema = @Schema(implementation = String.class))) })
//	@PostMapping(value = "/update-profile",produces = MediaType.APPLICATION_JSON_VALUE)
	//@RequestMapping(method=RequestMethod.POST, value = "/updateProfile",produces = MediaType.APPLICATION_JSON_VALUE)
	@PutMapping(value = "/update-profile",produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<LdapEntry> updateLiderConsoleUser(@RequestBody ProfileUpdate request) {
		if (!isOwnEntryOrAdmin(request.distinguishedName())) {
			logger.warn("Profile update denied. User: {} Target DN: {}", AuthenticationService.getUserName(), request.distinguishedName());
			return ResponseEntity
					.status(HttpStatus.FORBIDDEN)
					.build();
		}
		try {
			// forgot-password sends its link to this address, so changing it needs the current password
			boolean mailChanged = isMailChanged(request);
			if (mailChanged && !isCurrentPassword(request.currentPassword())) {
				logger.warn("Mail change denied, current password is wrong. User: {} Target DN: {}", AuthenticationService.getUserName(), request.distinguishedName());
				return ResponseEntity
						.status(HttpStatus.FORBIDDEN)
						.build();
			}
			if(!"".equals(request.cn())){
				ldapService.updateEntry(request.distinguishedName(), "cn", request.cn());
			}
			if(!"".equals(request.sn())){
				ldapService.updateEntry(request.distinguishedName(), "sn", request.sn());
			}
			if(!"".equals(request.telephoneNumber())){
				ldapService.updateEntry(request.distinguishedName(), "telephoneNumber", request.telephoneNumber());
			}
			if(mailChanged){
				ldapService.updateEntry(request.distinguishedName(), "mail", request.mail());
			}
			if(!"".equals(request.homePostalAddress())){
				ldapService.updateEntry(request.distinguishedName(), "homePostalAddress", request.homePostalAddress());
			}
			LdapEntry selectedEntry = ldapService.findSubEntries(request.distinguishedName(), "(objectclass=*)", new String[] {"*"}, SearchScope.OBJECT).get(0);
			operationLogService.saveOperationLog(OperationType.UPDATE,"Lider Arayüz kullanıcı bilgileri güncellendi.",null);

			return ResponseEntity
					.status(HttpStatus.OK)
					.body(selectedEntry);
					
		} catch (LdapException e) {
			e.printStackTrace();
			HttpHeaders headers = new HttpHeaders();
			return ResponseEntity.
					status(HttpStatus.EXPECTATION_FAILED).
					headers(headers)
					.build();
		}
	}
	
	@Operation(summary = "Matching password", description = "", tags = { "console-user" })
	@ApiResponses(value = { 
			  @ApiResponse(responseCode = "200", description = "Passwords matched"),
			  @ApiResponse(responseCode = "417", description = "Could not match password. Unexpected error occured", 
			    content = @Content(schema = @Schema(implementation = String.class))) })
	@PostMapping(value = "/matches-password",produces = MediaType.APPLICATION_JSON_VALUE)
	//@RequestMapping(method=RequestMethod.POST, value = "/matchesPassword",produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<Boolean> matchesLiderConsoleUserPassword(LdapEntry selectedEntry) {
		// uid comes from the session, not from the request: user can test only own password
		LdapEntry ldapUserEntry= getUserFromLdap(AuthenticationService.getUserName());
		if(ldapUserEntry != null && selectedEntry.getUserPassword() != null && !"".equals(selectedEntry.getUserPassword())){
			return ResponseEntity
					.status(HttpStatus.OK)
					.body(encoder.matches(selectedEntry.getUserPassword(), ldapUserEntry.getUserPassword()));					
		} 
		else {
			return ResponseEntity
					.status(HttpStatus.EXPECTATION_FAILED)
					.body(false);
		}
	}
	
	private boolean isMailChanged(ProfileUpdate request) throws LdapException {
		if (request.mail() == null || request.mail().isBlank()) {
			return false;
		}
		LdapEntry entry = ldapService.findSubEntries(request.distinguishedName(), "(objectclass=*)", new String[] {"*"}, SearchScope.OBJECT).get(0);
		return !request.mail().equals(entry.getAttributes().get("mail"));
	}

	/** Checks a password against the one of the logged in user in LDAP. */
	private boolean isCurrentPassword(String password) {
		if (password == null || password.isEmpty()) {
			return false;
		}
		LdapEntry entry = getUserFromLdap(AuthenticationService.getUserName());
		return entry != null && entry.getUserPassword() != null && encoder.matches(password, entry.getUserPassword());
	}

	static boolean isSameDn(String first, String second) {
		if (first == null || second == null || first.isBlank() || second.isBlank()) {
			return false;
		}
		try {
			return new LdapName(first).equals(new LdapName(second));
		} catch (InvalidNameException e) {
			return false;
		}
	}

	private LdapEntry getUserFromLdap(String userName) {
		LdapEntry ldapEntry = null;
		try {
			String filter= "(&(objectClass=pardusAccount)(objectClass=pardusLider)(uid=$1))".replace("$1", LdapFilterUtils.escape(userName));
			List<LdapEntry> ldapEntries  = ldapService.findSubEntries(configurationService.getUserLdapBaseDn(), filter,
					new String[] { "*" }, SearchScope.SUBTREE);
			if(ldapEntries.size()>0) {
				ldapEntry=ldapEntries.get(0);
			}
		} catch (Exception e) {
			logger.error(e.getMessage());
			
		}
		return ldapEntry;
	}

	// Object-level authorization: a user can change only own entry, ROLE_ADMIN can change any entry.
	private boolean isOwnEntryOrAdmin(String targetDn) {
		if (targetDn == null || targetDn.isBlank()) {
			return false;
		}
		User currentUser = AuthenticationService.getUser();
		if (currentUser.getRoles() != null && currentUser.getRoles().contains(RoleConstants.ROLE_ADMIN)) {
			return true;
		}
		return targetDn.equalsIgnoreCase(currentUser.getDn());
	}
}
