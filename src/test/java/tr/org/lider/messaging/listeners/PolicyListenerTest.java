package tr.org.lider.messaging.listeners;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.jivesoftware.smack.packet.Message;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.messaging.messages.ExecutePoliciesMessageImpl;
import tr.org.lider.messaging.subscribers.IPolicySubscriber;

@ExtendWith(MockitoExtension.class)
class PolicyListenerTest {

    private static final String FROM = "pc1@im.liderahenk.org/ahenk";

    @Mock
    private IMessagingService messagingService;
    @Mock
    private IPolicySubscriber subscriber;

    private PolicyListener listener;

    @BeforeEach
    void setUp() {
        listener = new PolicyListener(messagingService);
        listener.setSubscriber(subscriber);
    }

    private Message request() {
        Message message = new Message();
        message.setType(Message.Type.normal);
        message.setFrom(FROM);
        message.setBody("{\"type\": \"GET_POLICIES\", \"username\": \"test\", \"policyList\": {}}");
        return message;
    }

    @Test
    void nullResponse_sendsNothing() throws Exception {
        when(subscriber.messageReceived(any())).thenReturn(null);

        listener.processPacket(request());

        verify(messagingService, never()).sendMessage(anyString(), anyString());
    }

    @Test
    void validResponse_isSent() throws Exception {
        ExecutePoliciesMessageImpl response = new ExecutePoliciesMessageImpl();
        response.setUsername("test");
        when(subscriber.messageReceived(any())).thenReturn(response);

        listener.processPacket(request());

        verify(messagingService).sendMessage(contains("\"username\":\"test\""), eq(FROM));
    }
}
