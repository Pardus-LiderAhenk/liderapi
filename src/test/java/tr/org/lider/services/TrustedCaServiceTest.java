package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.jivesoftware.smack.SmackException.NotConnectedException;
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import com.fasterxml.jackson.databind.ObjectMapper;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.entities.AgentPropertyImpl;
import tr.org.lider.message.service.XMPPMessagingService;
import tr.org.lider.message.service.XmppTlsSettings;
import tr.org.lider.messaging.messages.ILiderMessage;
import tr.org.lider.messaging.messages.TrustedCaMessageImpl;
import tr.org.lider.repositories.AgentRepository;

class TrustedCaServiceTest {

	private static final String AGENT = "ahenk-1@im.liderahenk.org/ahenk";

	@TempDir
	Path temp;

	private XMPPMessagingService messaging;
	private AgentRepository agentRepository;

	@BeforeEach
	void setUp() {
		messaging = mock(XMPPMessagingService.class);
		agentRepository = mock(AgentRepository.class);
		lenient().when(messaging.isSecureConnection()).thenReturn(true);
	}

	static Path resource(String name) throws Exception {
		return Path.of(TrustedCaServiceTest.class.getResource("/xmpp-tls/" + name).toURI());
	}

	/** settings Lider's connection was built with */
	private static XmppTlsSettings connectedWith(String caFile) {
		XmppTlsSettings settings = new XmppTlsSettings(caFile, "required");
		settings.apply(XMPPTCPConnectionConfiguration.builder().setServiceName("im.liderahenk.org"));
		return settings;
	}

	@SuppressWarnings("unchecked")
	private TrustedCaService service(XmppTlsSettings settings) {
		ObjectProvider<XMPPMessagingService> provider = mock(ObjectProvider.class);
		lenient().when(provider.getIfAvailable()).thenReturn(messaging);
		return new TrustedCaService(settings, provider, agentRepository);
	}

	private TrustedCaService withInstallationCa() throws Exception {
		return service(connectedWith(resource("ca.pem").toString()));
	}

	private TrustedCaMessageImpl sent() throws Exception {
		ArgumentCaptor<ILiderMessage> message = ArgumentCaptor.forClass(ILiderMessage.class);
		verify(messaging).sendMessage(message.capture());
		return (TrustedCaMessageImpl) message.getValue();
	}

	private void agentVersion(String version) {
		AgentImpl agent = new AgentImpl();
		if (version != null) {
			agent.addProperty(new AgentPropertyImpl(null, agent, "agentVersion", version, new Date()));
		}
		when(agentRepository.findByJid("ahenk-1")).thenReturn(List.of(agent));
	}

	@Test
	void sendsToNewAgent() throws Exception {
		assertTrue(withInstallationCa().offer(AGENT, "2.1.0"));

		TrustedCaMessageImpl message = sent();
		assertEquals("ahenk-1@im.liderahenk.org", message.getRecipient());
		assertEquals(Files.readString(resource("ca.pem")).trim(), message.getCertificate().trim());
	}

	@Test
	void messageIsWhatAhenkReads() throws Exception {
		withInstallationCa().offer(AGENT, "2.1.0");

		@SuppressWarnings("unchecked")
		Map<String, Object> json = new ObjectMapper().readValue(new ObjectMapper().writeValueAsString(sent()), Map.class);
		assertEquals("TRUSTED_CA", json.get("type"));
		assertTrue(((String) json.get("certificate")).startsWith("-----BEGIN CERTIFICATE-----"));
		assertFalse(json.containsKey("recipient"));
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "2.0.4", "2.0.99", "1.9.0", "bilinmiyor" })
	void skipsOldAgent(String version) throws Exception {
		assertFalse(withInstallationCa().offer(AGENT, version));

		verify(messaging, never()).sendMessage(any(ILiderMessage.class));
	}

	@ParameterizedTest
	@ValueSource(strings = { "2.1.0", "2.1.3", "2.2", "3.0.0~beta1" })
	void sendsToAgentsSince210(String version) throws Exception {
		assertTrue(withInstallationCa().offer(AGENT, version));
	}

	@Test
	void skipsWhenConnectionIsPlain() throws Exception {
		when(messaging.isSecureConnection()).thenReturn(false);

		assertFalse(withInstallationCa().offer(AGENT, "2.1.0"));
		verify(messaging, never()).sendMessage(any(ILiderMessage.class));
	}

	@Test
	void skipsWhenNoCaConfigured() throws Exception {
		assertFalse(service(connectedWith("")).offer(AGENT, "2.1.0"));
		assertFalse(service(new XmppTlsSettings(resource("ca.pem").toString(), "auto")).offer(AGENT, "2.1.0"));
		verify(messaging, never()).sendMessage(any(ILiderMessage.class));
	}

	@Test
	void skipsWhenXmppIsNotUsed() throws Exception {
		@SuppressWarnings("unchecked")
		ObjectProvider<XMPPMessagingService> none = mock(ObjectProvider.class);

		assertFalse(new TrustedCaService(connectedWith(resource("ca.pem").toString()), none, agentRepository)
				.offer(AGENT, "2.1.0"));
	}

	@Test
	void sendsOnlyCaCertificates() throws Exception {
		Path both = Files.writeString(temp.resolve("ca-ve-sunucu.pem"),
				Files.readString(resource("server.pem")) + Files.readString(resource("ca.pem")));

		service(connectedWith(both.toString())).offer(AGENT, "2.1.0");

		String certificate = sent().getCertificate();
		assertEquals(Files.readString(resource("ca.pem")).trim(), certificate.trim());
	}

	@Test
	void sendsOncePerAgentSession() throws Exception {
		TrustedCaService service = withInstallationCa();

		assertTrue(service.offer(AGENT, "2.1.0"));
		assertFalse(service.offer("AHENK-1@im.liderahenk.org/baska", "2.1.0"));
		verify(messaging, times(1)).sendMessage(any(ILiderMessage.class));

		service.onAgentOffline(AGENT);
		assertTrue(service.offer(AGENT, "2.1.0"));
		verify(messaging, times(2)).sendMessage(any(ILiderMessage.class));
	}

	@Test
	void agentComingOnline_getsCa_byItsVersionInLider() throws Exception {
		agentVersion("2.1.0");

		withInstallationCa().onAgentOnline(AGENT);

		assertEquals("ahenk-1@im.liderahenk.org", sent().getRecipient());
	}

	@Test
	void agentComingOnline_withoutKnownVersion_getsNothing() throws Exception {
		agentVersion(null);

		withInstallationCa().onAgentOnline(AGENT);

		verify(messaging, never()).sendMessage(any(ILiderMessage.class));
	}

	@Test
	void agentComingOnlineAgain_getsCaAgain() throws Exception {
		agentVersion("2.1.0");
		TrustedCaService service = withInstallationCa();

		service.onAgentOnline(AGENT);
		service.onAgentOnline(AGENT);

		verify(messaging, times(2)).sendMessage(any(ILiderMessage.class));
	}

	@Test
	void failedSend_isTriedAgainNextTime() throws Exception {
		TrustedCaService service = withInstallationCa();
		doThrow(new NotConnectedException()).doNothing().when(messaging).sendMessage(any(ILiderMessage.class));

		assertFalse(service.offer(AGENT, "2.1.0"));
		assertTrue(service.offer(AGENT, "2.1.0"));
	}
}
