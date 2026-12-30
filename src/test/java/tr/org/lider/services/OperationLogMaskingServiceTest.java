package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.entities.OperationLogImpl;
import tr.org.lider.repositories.OperationLogRepository;

@ExtendWith(MockitoExtension.class)
class OperationLogMaskingServiceTest {

    @Mock
    private OperationLogRepository operationLogRepository;

    @InjectMocks
    private OperationLogMaskingService service;

    private static OperationLogImpl row(long id, String requestData) {
        OperationLogImpl row = new OperationLogImpl();
        row.setId(id);
        row.setRequestData(requestData.getBytes(StandardCharsets.UTF_8));
        return row;
    }

    private static String data(OperationLogImpl row) {
        return new String(row.getRequestData(), StandardCharsets.UTF_8);
    }

    @Test
    void masksOnlyRowsWithSecrets() {
        OperationLogImpl secret = row(3, "{\"adAdminPassword\":\"gizli\",\"adHostname\":\"dc1\"}");
        OperationLogImpl plain = row(7, "{\"isPasswordSet\":true}");
        when(operationLogRepository.findSensitiveAfter(eq(0L), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of(secret, plain));
        when(operationLogRepository.findSensitiveAfter(eq(7L), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of());

        assertEquals(1, service.maskExistingLogs());

        ArgumentCaptor<OperationLogImpl> captor = ArgumentCaptor.forClass(OperationLogImpl.class);
        verify(operationLogRepository).save(captor.capture());
        assertEquals(3L, captor.getValue().getId());
        assertEquals("{\"adAdminPassword\":\"********\",\"adHostname\":\"dc1\"}", data(captor.getValue()));
    }

    @Test
    void secondRunChangesNothing() {
        when(operationLogRepository.findSensitiveAfter(eq(0L), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of(row(3, "{\"adAdminPassword\":\"********\"}")));
        when(operationLogRepository.findSensitiveAfter(eq(3L), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of());

        assertEquals(0, service.maskExistingLogs());

        verify(operationLogRepository, never()).save(any());
    }

    @Test
    void failureOnOneRowDoesNotStopOthers() {
        OperationLogImpl first = row(1, "{\"password\":\"a\"}");
        OperationLogImpl second = row(2, "{\"password\":\"b\"}");
        when(operationLogRepository.findSensitiveAfter(eq(0L), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of(first, second));
        when(operationLogRepository.findSensitiveAfter(eq(2L), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of());
        when(operationLogRepository.save(any())).thenAnswer(invocation -> {
            OperationLogImpl row = invocation.getArgument(0);
            if (row.getId() == 1L) {
                throw new IllegalStateException("veritabanı hatası");
            }
            return row;
        });

        assertEquals(1, service.maskExistingLogs());

        verify(operationLogRepository).save(second);
    }

    @Test
    void readsInChunksUntilEmpty() {
        List<OperationLogImpl> chunk = new ArrayList<>();
        for (long id = 1; id <= OperationLogMaskingService.CHUNK_SIZE; id++) {
            chunk.add(row(id, "{\"x\":1}"));
        }
        long last = OperationLogMaskingService.CHUNK_SIZE;
        when(operationLogRepository.findSensitiveAfter(eq(0L), eq(OperationLogMaskingService.CHUNK_SIZE))).thenReturn(chunk);
        when(operationLogRepository.findSensitiveAfter(eq(last), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of(row(last + 1, "{\"token\":\"t\"}")));
        when(operationLogRepository.findSensitiveAfter(eq(last + 1), eq(OperationLogMaskingService.CHUNK_SIZE)))
                .thenReturn(List.of());

        assertEquals(1, service.maskExistingLogs());
    }
}
