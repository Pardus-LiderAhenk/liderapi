package tr.org.lider.messaging.messages;

import java.util.Date;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import tr.org.lider.messaging.enums.LiderMessageType;

/**
 * CA certificates (PEM) Lider verifies the XMPP server with. ahenk 2.1.0 and later keep them and from then on
 * connect only over TLS verified with them (ahenk TrustStore decides when it takes them).
 */
@JsonIgnoreProperties(ignoreUnknown = true, value = { "recipient" })
public class TrustedCaMessageImpl implements ILiderMessage {

	private static final long serialVersionUID = -6059372407183126442L;

	private final String recipient;
	private final String certificate;
	private final Date timestamp;

	public TrustedCaMessageImpl(String recipient, String certificate, Date timestamp) {
		this.recipient = recipient;
		this.certificate = certificate;
		this.timestamp = timestamp;
	}

	@Override
	public LiderMessageType getType() {
		return LiderMessageType.TRUSTED_CA;
	}

	@Override
	public String getRecipient() {
		return recipient;
	}

	public String getCertificate() {
		return certificate;
	}

	@Override
	public Date getTimestamp() {
		return timestamp;
	}

	@Override
	public String toString() {
		return "TrustedCaMessageImpl [recipient=" + recipient + ", timestamp=" + timestamp + "]";
	}
}
