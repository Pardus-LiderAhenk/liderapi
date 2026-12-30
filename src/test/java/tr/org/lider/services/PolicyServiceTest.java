package tr.org.lider.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tr.org.lider.entities.PolicyImpl;
import tr.org.lider.repositories.PolicyRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PolicyServiceTest {

    @Mock
    private PolicyRepository policyRepository;

    @Mock
    private OperationLogService operationLogService;

    @InjectMocks
    private PolicyService policyService;

    @Test
    void add_NewPolicy_IsSaved() {
        PolicyImpl policy = new PolicyImpl();
        policy.setLabel("test");
        when(policyRepository.save(policy)).thenAnswer(invocation -> {
            policy.setId(5L);
            return policy;
        });

        assertEquals("5-1", policyService.add(policy).getPolicyVersion());
    }

    @Test
    void add_PolicyWithId_IsRejectedAndNotSaved() {
        PolicyImpl policy = new PolicyImpl();
        policy.setId(1L);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> policyService.add(policy));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(policyRepository, operationLogService);
    }
}
