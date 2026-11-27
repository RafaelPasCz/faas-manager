package com.portfolio.faasmanager.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.portfolio.faasmanager.exception.GlobalExceptionHandler;
import com.portfolio.faasmanager.model.ExecutionLog;
import com.portfolio.faasmanager.model.FunctionInstance;
import com.portfolio.faasmanager.repository.ExecutionLogRepository;
import com.portfolio.faasmanager.service.FaasAgentService;

@ExtendWith(MockitoExtension.class)
class ExecutionLogControllerTest {

    @Mock
    private ExecutionLogRepository executionLogRepository;

    @Mock
    private FaasAgentService faasAgentService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ExecutionLogController controller = new ExecutionLogController(
            executionLogRepository,
            faasAgentService
        );
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }

    @Test
    void createNewExecutionLog_shouldSaveValidLogAndReturn201() throws Exception {
        when(executionLogRepository.save(any(ExecutionLog.class))).thenAnswer(inv -> {
            ExecutionLog saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 100L);
            return saved;
        });

        String payload = """
            {
              "executedAt": "2026-11-26T10:15:30",
              "requestDurationMs": 24,
              "statusCode": 200,
              "success": true,
              "functionInstance": {"id": 1}
            }
            """;

        mockMvc.perform(post("/api/execution-logs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(100))
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.requestDurationMs").value(24))
            .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void createNewExecutionLog_shouldReturn400WhenExecutedAtOrFunctionInstanceMissing() throws Exception {
        String missingExecutedAt = """
            {
              "requestDurationMs": 10,
              "statusCode": 200,
              "success": true,
              "functionInstance": {"id": 1}
            }
            """;

        mockMvc.perform(post("/api/execution-logs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(missingExecutedAt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

        String missingInstance = """
            {
              "executedAt": "2026-11-26T10:15:30",
              "requestDurationMs": 10,
              "statusCode": 200,
              "success": true
            }
            """;

        mockMvc.perform(post("/api/execution-logs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(missingInstance))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

        verifyNoInteractions(executionLogRepository);
    }

    @Test
    void findAll_shouldSyncAllDevicesLogsAndReturnList() throws Exception {
        ExecutionLog log = createLog(1L, 12L, 200, true);
        when(executionLogRepository.findAll()).thenReturn(List.of(log));

        mockMvc.perform(get("/api/execution-logs/find-all"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(1))
            .andExpect(jsonPath("$[0].statusCode").value(200));

        verify(faasAgentService).syncAllDevicesExecutionLogs();
    }

    @Test
    void findByDeviceId_shouldSyncDeviceLogsAndReturnOrderedList() throws Exception {
        ExecutionLog log = createLog(2L, 45L, 500, false);
        when(executionLogRepository.findByFunctionInstance_DeviceIdOrderByExecutedAtDesc(7L))
            .thenReturn(List.of(log));

        mockMvc.perform(get("/api/execution-logs/device/7"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(2))
            .andExpect(jsonPath("$[0].requestDurationMs").value(45))
            .andExpect(jsonPath("$[0].success").value(false));

        verify(faasAgentService).syncExecutionLogsByDeviceId(7L);
    }

    private ExecutionLog createLog(Long id, long durationMs, int statusCode, boolean success) {
        FunctionInstance instance = new FunctionInstance();
        ReflectionTestUtils.setField(instance, "id", 1L);
        ExecutionLog log = new ExecutionLog(durationMs, success, instance);
        ReflectionTestUtils.setField(log, "id", id);
        log.setStatusCode(statusCode);
        log.setExecutedAt(LocalDateTime.of(2026, 11, 26, 10, 15, 30));
        return log;
    }
}
