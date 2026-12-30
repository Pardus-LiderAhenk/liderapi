package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;

import tr.org.lider.dto.OperationLogDTO;
import tr.org.lider.entities.OperationLogImpl;
import tr.org.lider.entities.OperationType;
import tr.org.lider.repositories.OperationLogRepository;

@ExtendWith(MockitoExtension.class)
class OperationLogServiceTest {

    private static final String DN = "uid=kisitli,ou=Users,dc=liderahenk,dc=org";

    @Mock
    private OperationLogRepository operationLogRepository;
    @Mock
    private HttpServletRequest httpRequest;

    @InjectMocks
    private OperationLogService operationLogService;

    private MockedStatic<AuthenticationService> authentication;

    private final Page<OperationLogImpl> page = new PageImpl<>(java.util.List.of());

    @BeforeEach
    void setUp() {
        authentication = Mockito.mockStatic(AuthenticationService.class);
        authentication.when(AuthenticationService::getDn).thenReturn(DN);
    }

    @AfterEach
    void tearDown() {
        authentication.close();
    }

    private OperationLogDTO request(String operationType) {
        OperationLogDTO dto = new OperationLogDTO();
        dto.setPageNumber(1);
        dto.setPageSize(10);
        dto.setOperationType(operationType);
        return dto;
    }

    @Test
    void login_returnsOnlyOwnLoginRecords() {
        when(operationLogRepository.findByUserIdAndOperationType(eq(DN), eq(5), any(Pageable.class))).thenReturn(page);

        assertSame(page, operationLogService.getLoginLogsByLiderConsole(request("login")));

        verify(operationLogRepository).findByUserIdAndOperationType(eq(DN), eq(5), any(Pageable.class));
        verifyNoMoreInteractions(operationLogRepository);
    }

    @Test
    void logout_returnsOnlyOwnLogoutRecords() {
        when(operationLogRepository.findByUserIdAndOperationType(eq(DN), eq(6), any(Pageable.class))).thenReturn(page);

        assertSame(page, operationLogService.getLoginLogsByLiderConsole(request("logout")));

        verifyNoMoreInteractions(operationLogRepository);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "all", "7" })
    void otherSelections_returnAllOwnRecords(String operationType) {
        when(operationLogRepository.findByUserId(eq(DN), any(Pageable.class))).thenReturn(page);

        assertSame(page, operationLogService.getLoginLogsByLiderConsole(request(operationType)));

        verifyNoMoreInteractions(operationLogRepository);
    }

    @Test
    void lastActivity_returnsOnlyRecordsOfThatUser() {
        when(operationLogRepository.findByUserId(eq(DN), any(Pageable.class))).thenReturn(page);

        assertSame(page, operationLogService.getLastActivityByUserIdDescLimitTen(DN));

        verifyNoMoreInteractions(operationLogRepository);
    }

    private String savedRequestData() {
        ArgumentCaptor<OperationLogImpl> captor = ArgumentCaptor.forClass(OperationLogImpl.class);
        verify(operationLogRepository).save(captor.capture());
        return new String(captor.getValue().getRequestData(), StandardCharsets.UTF_8);
    }

    @Test
    void saveOperationLog_masksRequestData() {
        authentication.when(AuthenticationService::isLogged).thenReturn(true);

        operationLogService.saveOperationLog(OperationType.UPDATE, "AD ayarı",
                "{\"adAdminPassword\":\"gizli\",\"adHostname\":\"dc1\"}".getBytes(StandardCharsets.UTF_8));

        assertEquals("{\"adAdminPassword\":\"********\",\"adHostname\":\"dc1\"}", savedRequestData());
    }

    @Test
    void saveOperationLogWithIds_masksRequestData() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        try {
            operationLogService.saveOperationLog(OperationType.EXECUTE_TASK, "görev",
                    "{\"RootPassword\":\"gizli\",\"script\":\"echo 1\"}".getBytes(StandardCharsets.UTF_8), 1L, null, null);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        assertEquals("{\"RootPassword\":\"********\",\"script\":\"echo 1\"}", savedRequestData());
    }
}
