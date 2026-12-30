package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.entities.AgentPropertyImpl;
import tr.org.lider.messaging.enums.Protocol;
import tr.org.lider.messaging.messages.FileServerConf;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.security.AgentFileGrant;
import tr.org.lider.security.AgentFileGrant.Operation;
import tr.org.lider.security.AgentFileTokenService;

@ExtendWith(MockitoExtension.class)
class FileServerConfProviderTest {

	private static final String LIDER_URL = "http://192.0.2.10:8080";

	@Mock
	private ConfigurationService configService;
	@Mock
	private AgentRepository agentRepository;

	@InjectMocks
	private FileServerConfProvider provider;

	private final AgentFileTokenService tokens = new AgentFileTokenService("Anahtar", "Jwt");

	@BeforeEach
	void setUp() {
		ReflectionTestUtils.setField(provider, "tokens", tokens);
		ReflectionTestUtils.setField(provider, "transfer", "ssh");
		ReflectionTestUtils.setField(provider, "liderUrl", LIDER_URL);
	}

	private void agentVersion(String version) {
		AgentImpl agent = new AgentImpl();
		if (version != null) {
			agent.addProperty(new AgentPropertyImpl(null, agent, "agentVersion", version, new Date()));
		}
		lenient().when(agentRepository.findByJid("Ahenk-1")).thenReturn(List.of(agent));
	}

	private void sshAccount() {
		lenient().when(configService.getFileServerConf("ahenk-1"))
				.thenReturn(new FileServerConf(Map.of("path", "/agent-files/ahenk-1/"), Protocol.SSH));
	}

	private AgentFileGrant grantOf(FileServerConf conf) {
		assertEquals(Protocol.LIDER, conf.getProtocol());
		assertEquals(LIDER_URL, conf.getParameterMap().get("url"));
		assertEquals(2, conf.getParameterMap().size());
		return tokens.verify((String) conf.getParameterMap().get("token")).orElseThrow();
	}

	@ParameterizedTest
	@ValueSource(strings = { "CHECK_PACKAGE", "PACKAGES", "SERVICE_LIST", "PACKAGE_SOURCES", "EXECUTE_SCRIPT",
			"installed_packages" })
	void taskWithoutFile_getsNoFileServerAccount(String commandClsId) {
		assertNull(provider.forTask(commandClsId, "Ahenk-1", 7L, false));
		verifyNoInteractions(configService);
	}

	@ParameterizedTest
	@NullAndEmptySource
	void taskWithoutCommand_getsNoFileServerAccount(String commandClsId) {
		assertNull(provider.forTask(commandClsId, "ahenk-1", 7L, true));
		verifyNoInteractions(configService);
	}

	@ParameterizedTest
	@ValueSource(strings = { "INSTALLED_PACKAGES", "GET_SERVICES", "MULTIPLE-FILE-TRANSFER" })
	void fileTask_getsFileServerAccountOfAgent(String commandClsId) {
		agentVersion("2.1.0");
		FileServerConf conf = new FileServerConf(Map.of("path", "/agent-files/ahenk-1/"), Protocol.SSH);
		when(configService.getFileServerConf("ahenk-1")).thenReturn(conf);

		assertSame(conf, provider.forTask(commandClsId, "Ahenk-1", 7L, false));
	}

	@ParameterizedTest
	@ValueSource(strings = { "INSTALLED_PACKAGES", "MULTIPLE-FILE-TRANSFER" })
	void scheduledFileTask_getsFileServerAccountOfAgent(String commandClsId) {
		FileServerConf conf = new FileServerConf(Map.of("path", "/agent-files/ahenk-1/"), Protocol.SSH);
		when(configService.getFileServerConf("ahenk-1")).thenReturn(conf);

		assertSame(conf, provider.forTask(commandClsId, "ahenk-1", 7L, true));
	}

	@ParameterizedTest
	@ValueSource(strings = { "2.1.0", "2.1.0~lab8", "2.1.1", "2.10.0", "10.0.0" })
	void liderTransfer_newAgent_getsATokenInsteadOfTheAccount(String version) {
		ReflectionTestUtils.setField(provider, "transfer", "lider");
		agentVersion(version);
		Instant before = Instant.now();

		AgentFileGrant grant = grantOf(provider.forTask("INSTALLED_PACKAGES", "Ahenk-1", 7L, false));

		assertEquals("ahenk-1", grant.agentUid());
		assertEquals(7L, grant.taskId());
		assertEquals(Operation.UPLOAD, grant.operation());
		long days = Duration.ofSeconds(grant.expiresAt() - before.getEpochSecond()).toDays();
		assertTrue(days >= 6 && days <= 7, "expires in " + days + " days");
		verify(configService, never()).getFileServerConf(anyString());
	}

	@ParameterizedTest
	@ValueSource(strings = { "2.0.4", "2.0.10", "1.9.9", "", "bilinmiyor", "99999999999.0.0" })
	void liderTransfer_olderAgent_keepsTheAccount(String version) {
		ReflectionTestUtils.setField(provider, "transfer", "lider");
		agentVersion(version);
		sshAccount();

		assertEquals(Protocol.SSH, provider.forTask("GET_SERVICES", "Ahenk-1", 7L, false).getProtocol());
	}

	@Test
	void liderTransfer_agentWithoutVersion_keepsTheAccount() {
		ReflectionTestUtils.setField(provider, "transfer", "lider");
		agentVersion(null);
		sshAccount();

		assertEquals(Protocol.SSH, provider.forTask("GET_SERVICES", "Ahenk-1", 7L, false).getProtocol());
		when(agentRepository.findByJid("Ahenk-1")).thenReturn(List.of());
		assertEquals(Protocol.SSH, provider.forTask("GET_SERVICES", "Ahenk-1", 7L, false).getProtocol());
	}

	@ParameterizedTest
	@ValueSource(strings = { "ssh", "SSH", "", "bilinmeyen" })
	void sshTransfer_everyAgent_keepsTheAccount(String transfer) {
		ReflectionTestUtils.setField(provider, "transfer", transfer);
		agentVersion("2.1.0");
		sshAccount();

		assertEquals(Protocol.SSH, provider.forTask("INSTALLED_PACKAGES", "Ahenk-1", 7L, false).getProtocol());
	}

	@Test
	void liderTransfer_withoutLiderAddress_keepsTheAccount() {
		ReflectionTestUtils.setField(provider, "transfer", "lider");
		ReflectionTestUtils.setField(provider, "liderUrl", "");
		agentVersion("2.1.0");
		sshAccount();

		assertEquals(Protocol.SSH, provider.forTask("INSTALLED_PACKAGES", "Ahenk-1", 7L, false).getProtocol());
	}

	@Test
	void liderTransfer_fileSharing_getsADownloadToken() {
		ReflectionTestUtils.setField(provider, "transfer", "lider");
		agentVersion("2.1.0");

		assertEquals(Operation.DOWNLOAD,
				grantOf(provider.forTask("MULTIPLE-FILE-TRANSFER", "Ahenk-1", 7L, false)).operation());
	}

	@Test
	void liderTransfer_scheduledTask_tokenLastsAsLongAsTheTask() {
		ReflectionTestUtils.setField(provider, "transfer", "lider");
		agentVersion("2.1.0");

		AgentFileGrant grant = grantOf(provider.forTask("MULTIPLE-FILE-TRANSFER", "Ahenk-1", 7L, true));

		assertTrue(grant.scheduled());
		assertEquals(0, grant.expiresAt());
	}
}
