package com.portfolio.faasmanager.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.portfolio.faasmanager.exception.AttributeException;
import com.portfolio.faasmanager.exception.ResourceCreationException;
import com.portfolio.faasmanager.exception.ResourceDeleteException;
import com.portfolio.faasmanager.model.Device;
import com.portfolio.faasmanager.model.ExecutionLog;
import com.portfolio.faasmanager.model.Function;
import com.portfolio.faasmanager.model.FunctionInstance;
import com.portfolio.faasmanager.repository.DeviceRepository;
import com.portfolio.faasmanager.repository.ExecutionLogRepository;
import com.portfolio.faasmanager.repository.FunctionInstanceRepository;

@ExtendWith(MockitoExtension.class)
class FaasAgentServiceTest {

    @Mock
    private DeviceRepository deviceRepository;

    @Mock
    private FunctionInstanceRepository instanceRepository;

    @Mock
    private ExecutionLogRepository executionLogRepository;

    @Mock
    private RestTemplate restTemplate;

    private FaasAgentService faasAgentService;

    @BeforeEach
    void setUp() {
        faasAgentService = new FaasAgentService(
            deviceRepository,
            instanceRepository,
            executionLogRepository,
            restTemplate
        );
    }

    @Test
    void deployToAgent_shouldReturnIdleAndSendExpectedPayload() {
        Device device = createFunctionHostDevice(1L, "edge-1", "192.168.1.50", null);
        Function function = createFunction("hello-python", "switchfaas/hello-python:latest");

        String agentJson = """
            {"functionName":"hello-python","status":"RUNNING","executionState":"IDLE","activeRequests":0}
            """;
        when(restTemplate.postForEntity(eq("http://192.168.1.50:8081/deploy"), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok(agentJson));

        String status = faasAgentService.deployToAgent(device, function);

        assertThat(status).isEqualTo("IDLE");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(
            eq("http://192.168.1.50:8081/deploy"),
            entityCaptor.capture(),
            eq(String.class)
        );

        HttpEntity<Map<String, Object>> captured = entityCaptor.getValue();
        assertThat(captured.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(captured.getBody())
            .containsEntry("functionName", "hello-python")
            .containsEntry("imageName", "switchfaas/hello-python:latest");
    }

    @Test
    void deployToAgent_shouldMapExecutingAndStoppedStatuses() {
        Device device = createFunctionHostDevice(1L, "edge-1", "192.168.1.50", null);
        Function function = createFunction("hello-python", "switchfaas/hello-python:latest");

        when(restTemplate.postForEntity(eq("http://192.168.1.50:8081/deploy"), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok("{\"status\":\"RUNNING\",\"executionState\":\"EXECUTING\",\"activeRequests\":0}"))
            .thenReturn(ResponseEntity.ok("{\"status\":\"RUNNING\",\"executionState\":\"IDLE\",\"activeRequests\":2}"))
            .thenReturn(ResponseEntity.ok("{\"status\":\"STOPPED\",\"executionState\":\"IDLE\",\"activeRequests\":0}"));

        assertThat(faasAgentService.deployToAgent(device, function)).isEqualTo("EXECUTING");
        assertThat(faasAgentService.deployToAgent(device, function)).isEqualTo("EXECUTING");
        assertThat(faasAgentService.deployToAgent(device, function)).isEqualTo("STOPPED");
    }

    @Test
    void deployToAgent_shouldUseCustomGatewayPortAndRewriteLoopbackWhenAliasConfigured() {
        ReflectionTestUtils.setField(faasAgentService, "hostLoopbackAlias", "host.docker.internal");

        Device localDevice = createFunctionHostDevice(1L, "local-node", "127.0.0.1", 9095);
        Function function = createFunction("hello-python", "switchfaas/hello-python:latest");

        when(restTemplate.postForEntity(eq("http://host.docker.internal:9095/deploy"), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok("{\"status\":\"RUNNING\",\"executionState\":\"IDLE\",\"activeRequests\":0}"));

        String status = faasAgentService.deployToAgent(localDevice, function);

        assertThat(status).isEqualTo("IDLE");
        verify(restTemplate).postForEntity(
            eq("http://host.docker.internal:9095/deploy"),
            any(HttpEntity.class),
            eq(String.class)
        );
    }

    @Test
    void deployToAgent_shouldThrowAttributeExceptionWhenDeviceOrIpIsMissing() {
        Function function = createFunction("hello-python", "switchfaas/hello-python:latest");

        assertThatThrownBy(() -> faasAgentService.deployToAgent(null, function))
            .isInstanceOf(AttributeException.class);

        Device withoutIp = createFunctionHostDevice(1L, "no-ip", "   ", null);
        assertThatThrownBy(() -> faasAgentService.deployToAgent(withoutIp, function))
            .isInstanceOf(AttributeException.class);

        verifyNoInteractions(restTemplate);
    }

    @Test
    void deployToAgent_shouldThrowResourceCreationExceptionOnHttpOrNetworkError() {
        Device device = createFunctionHostDevice(1L, "edge-1", "192.168.1.50", null);
        Function function = createFunction("hello-python", "switchfaas/hello-python:latest");

        HttpServerErrorException httpError = HttpServerErrorException.create(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Internal Server Error",
            HttpHeaders.EMPTY,
            "falha docker".getBytes(StandardCharsets.UTF_8),
            StandardCharsets.UTF_8
        );

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
            .thenThrow(httpError)
            .thenThrow(new ResourceAccessException("Connection refused"));

        assertThatThrownBy(() -> faasAgentService.deployToAgent(device, function))
            .isInstanceOf(ResourceCreationException.class)
            .hasMessageContaining("500");

        assertThatThrownBy(() -> faasAgentService.deployToAgent(device, function))
            .isInstanceOf(ResourceCreationException.class)
            .hasMessageContaining("Connection refused");
    }

    @Test
    void undeployFromAgent_shouldCallDeleteEndpoint() {
        Device device = createFunctionHostDevice(1L, "edge-1", "192.168.1.50", null);
        Function function = createFunction("hello-python", "switchfaas/hello-python:latest");

        faasAgentService.undeployFromAgent(device, function);

        verify(restTemplate).delete("http://192.168.1.50:8081/function/hello-python");
    }

    @Test
    void undeployFromAgent_shouldIgnoreNotFoundAndThrowOnConflictOrServerError() {
        Device device = createFunctionHostDevice(1L, "edge-1", "192.168.1.50", null);
        Function function = createFunction("hello-python", "switchfaas/hello-python:latest");

        HttpClientErrorException notFound = HttpClientErrorException.create(
            HttpStatus.NOT_FOUND,
            "Not Found",
            HttpHeaders.EMPTY,
            new byte[0],
            StandardCharsets.UTF_8
        );
        doThrow(notFound).when(restTemplate).delete("http://192.168.1.50:8081/function/hello-python");

        faasAgentService.undeployFromAgent(device, function);

        HttpClientErrorException conflict = HttpClientErrorException.create(
            HttpStatus.CONFLICT,
            "Conflict",
            HttpHeaders.EMPTY,
            "busy".getBytes(StandardCharsets.UTF_8),
            StandardCharsets.UTF_8
        );
        doThrow(conflict).when(restTemplate).delete("http://192.168.1.50:8081/function/hello-python");

        assertThatThrownBy(() -> faasAgentService.undeployFromAgent(device, function))
            .isInstanceOf(ResourceDeleteException.class)
            .hasMessageContaining("requisições ativas");

        HttpServerErrorException serverError = HttpServerErrorException.create(
            HttpStatus.BAD_GATEWAY,
            "Bad Gateway",
            HttpHeaders.EMPTY,
            "down".getBytes(StandardCharsets.UTF_8),
            StandardCharsets.UTF_8
        );
        doThrow(serverError).when(restTemplate).delete("http://192.168.1.50:8081/function/hello-python");

        assertThatThrownBy(() -> faasAgentService.undeployFromAgent(device, function))
            .isInstanceOf(ResourceDeleteException.class)
            .hasMessageContaining("502");
    }

    @Test
    void syncDeviceInstances_shouldUpdateChangedStatusesAndMarkMissing() {
        Device device = createFunctionHostDevice(1L, "edge-1", "192.168.1.50", null);

        FunctionInstance instExecuting = createInstance(10L, device, "fn-exec", "IDLE", true);
        FunctionInstance instStopped = createInstance(11L, device, "fn-stop", "IDLE", true);
        FunctionInstance instMissing = createInstance(12L, device, "fn-miss", "IDLE", true);
        FunctionInstance instUnchanged = createInstance(13L, device, "fn-same", "IDLE", true);

        String agentJson = """
            [
              {"functionName":"fn-exec","status":"RUNNING","executionState":"EXECUTING","activeRequests":1},
              {"functionName":"fn-stop","status":"STOPPED","executionState":"IDLE","activeRequests":0},
              {"functionName":"fn-same","status":"RUNNING","executionState":"IDLE","activeRequests":0}
            ]
            """;
        when(restTemplate.getForObject("http://192.168.1.50:8081/functions", String.class))
            .thenReturn(agentJson);

        faasAgentService.syncDeviceInstances(device, List.of(instExecuting, instStopped, instMissing, instUnchanged));

        assertThat(instExecuting.getStatus()).isEqualTo("EXECUTING");
        assertThat(instStopped.getStatus()).isEqualTo("STOPPED");
        assertThat(instMissing.getStatus()).isEqualTo("MISSING");
        assertThat(instUnchanged.getStatus()).isEqualTo("IDLE");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FunctionInstance>> savedCaptor = ArgumentCaptor.forClass(List.class);
        verify(instanceRepository).saveAll(savedCaptor.capture());
        assertThat(savedCaptor.getValue()).containsExactlyInAnyOrder(instExecuting, instStopped, instMissing);
    }

    @Test
    void syncDeviceInstances_shouldNotSaveWhenNothingChangedAndIgnoreInactiveOrNonFunctionHost() {
        Device device = createFunctionHostDevice(1L, "edge-1", "192.168.1.50", null);
        FunctionInstance instUnchanged = createInstance(10L, device, "fn-same", "IDLE", true);

        when(restTemplate.getForObject("http://192.168.1.50:8081/functions", String.class))
            .thenReturn("[{\"functionName\":\"fn-same\",\"status\":\"RUNNING\",\"executionState\":\"IDLE\",\"activeRequests\":0}]");

        faasAgentService.syncDeviceInstances(device, List.of(instUnchanged));
        verify(instanceRepository, never()).saveAll(any());

        Device inactiveDevice = createFunctionHostDevice(2L, "inactive", "192.168.1.51", null);
        inactiveDevice.setActive(false);

        Device nonHostDevice = createFunctionHostDevice(3L, "prom-only", "192.168.1.52", null);
        nonHostDevice.setIsFunctionHost(false);

        faasAgentService.syncDeviceInstances(inactiveDevice, List.of(instUnchanged));
        faasAgentService.syncDeviceInstances(nonHostDevice, List.of(instUnchanged));

        verify(restTemplate, never()).getForObject("http://192.168.1.51:8081/functions", String.class);
        verify(restTemplate, never()).getForObject("http://192.168.1.52:8081/functions", String.class);
    }

    @Test
    void syncDeviceExecutionLogs_shouldDeduplicateSaveNewLogsAndRequestIncrementallyNextTime() {
        Device device = createFunctionHostDevice(7L, "edge-7", "192.168.1.70", null);
        FunctionInstance helloInstance = createInstance(21L, device, "hello-python", "IDLE", true);

        when(instanceRepository.findByDeviceId(7L)).thenReturn(List.of(helloInstance));
        when(executionLogRepository.existsByFunctionInstance_Device_IdAndAgentLogIdAndExecutedAt(
            eq(7L), eq(1L), any(LocalDateTime.class))).thenReturn(true);
        when(executionLogRepository.existsByFunctionInstance_Device_IdAndAgentLogIdAndExecutedAt(
            eq(7L), eq(2L), any(LocalDateTime.class))).thenReturn(false);

        String firstBatch = """
            [
              {"id":1,"functionName":"hello-python","statusCode":200,"requestDurationMs":15,"success":true,"executedAt":"2026-11-25T12:00:00Z"},
              {"id":2,"functionName":"hello-python","statusCode":500,"requestDurationMs":82,"success":false,"executedAt":"2026-11-25T12:01:00Z"},
              {"id":3,"functionName":"unknown-fn","statusCode":200,"requestDurationMs":10,"success":true,"executedAt":"2026-11-25T12:02:00Z"}
            ]
            """;
        when(restTemplate.getForObject("http://192.168.1.70:8081/logs", String.class))
            .thenReturn(firstBatch);
        when(restTemplate.getForObject("http://192.168.1.70:8081/logs?afterId=3", String.class))
            .thenReturn("[]");

        faasAgentService.syncDeviceExecutionLogs(device);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ExecutionLog>> logsCaptor = ArgumentCaptor.forClass(List.class);
        verify(executionLogRepository).saveAll(logsCaptor.capture());

        List<ExecutionLog> saved = logsCaptor.getValue();
        assertThat(saved).hasSize(1);
        ExecutionLog log = saved.get(0);
        assertThat(log.getAgentLogId()).isEqualTo(2L);
        assertThat(log.getStatusCode()).isEqualTo(500);
        assertThat(log.getRequestDurationMs()).isEqualTo(82L);
        assertThat(log.isSuccess()).isFalse();
        assertThat(log.getFunctionInstance()).isSameAs(helloInstance);

        faasAgentService.syncDeviceExecutionLogs(device);

        verify(restTemplate).getForObject("http://192.168.1.70:8081/logs?afterId=3", String.class);
    }

    private Device createFunctionHostDevice(Long id, String name, String ip, Integer gatewayPort) {
        Device device = new Device();
        ReflectionTestUtils.setField(device, "id", id);
        device.setName(name);
        device.setIpAddress(ip);
        device.setGatewayPort(gatewayPort);
        device.setIsFunctionHost(true);
        device.setActive(true);
        return device;
    }

    private Function createFunction(String name, String image) {
        Function function = new Function();
        function.setName(name);
        function.setDockerImage(image);
        function.setRuntime("Python 3.12");
        return function;
    }

    private FunctionInstance createInstance(Long id, Device device, String functionName, String status, boolean active) {
        Function fn = createFunction(functionName, "switchfaas/" + functionName + ":latest");
        FunctionInstance instance = new FunctionInstance();
        ReflectionTestUtils.setField(instance, "id", id);
        instance.setDevice(device);
        instance.setFunction(fn);
        instance.setStatus(status);
        instance.setActive(active);
        return instance;
    }
}
