package com.portfolio.faasmanager.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.portfolio.faasmanager.exception.GlobalExceptionHandler;
import com.portfolio.faasmanager.model.Device;
import com.portfolio.faasmanager.model.Function;
import com.portfolio.faasmanager.model.FunctionInstance;
import com.portfolio.faasmanager.repository.DeviceRepository;
import com.portfolio.faasmanager.repository.FunctionInstanceRepository;
import com.portfolio.faasmanager.repository.FunctionRepository;
import com.portfolio.faasmanager.service.FaasAgentService;

@ExtendWith(MockitoExtension.class)
class FunctionInstanceControllerTest {

    @Mock
    private FunctionInstanceRepository instanceRepository;

    @Mock
    private FunctionRepository functionRepository;

    @Mock
    private DeviceRepository deviceRepository;

    @Mock
    private FaasAgentService faasAgentService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        FunctionInstanceController controller = new FunctionInstanceController(
            instanceRepository,
            functionRepository,
            deviceRepository,
            faasAgentService
        );
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }

    @Test
    void deploy_shouldReturn201AndPersistIdleInstance() throws Exception {
        Function function = createFunction(1L, "hello-python");
        Device device = createDevice(2L, "edge-1", true);

        when(functionRepository.findById(1L)).thenReturn(Optional.of(function));
        when(deviceRepository.findById(2L)).thenReturn(Optional.of(device));
        when(instanceRepository.findFirstByFunctionIdAndDeviceIdAndActiveTrue(1L, 2L))
            .thenReturn(Optional.empty());
        when(faasAgentService.deployToAgent(device, function)).thenReturn("IDLE");
        when(instanceRepository.save(any(FunctionInstance.class))).thenAnswer(inv -> {
            FunctionInstance saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 10L);
            return saved;
        });

        mockMvc.perform(post("/api/function-instances/deploy")
                .param("functionId", "1")
                .param("deviceId", "2"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(10))
            .andExpect(jsonPath("$.status").value("IDLE"))
            .andExpect(jsonPath("$.active").value(true));

        verify(faasAgentService).deployToAgent(device, function);
    }

    @Test
    void deploy_shouldReturn404WhenFunctionOrDeviceNotFound() throws Exception {
        when(functionRepository.findById(99L)).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/function-instances/deploy")
                .param("functionId", "99")
                .param("deviceId", "2"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.error").value("Recurso não encontrado"));

        Function function = createFunction(1L, "hello-python");
        when(functionRepository.findById(1L)).thenReturn(Optional.of(function));
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/function-instances/deploy")
                .param("functionId", "1")
                .param("deviceId", "99"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.error").value("Recurso não encontrado"));

        verifyNoInteractions(faasAgentService);
    }

    @Test
    void deploy_shouldReturn400WhenDeviceIsNotFunctionHost() throws Exception {
        Function function = createFunction(1L, "hello-python");
        Device nonHost = createDevice(2L, "prom-only", false);

        when(functionRepository.findById(1L)).thenReturn(Optional.of(function));
        when(deviceRepository.findById(2L)).thenReturn(Optional.of(nonHost));

        mockMvc.perform(post("/api/function-instances/deploy")
                .param("functionId", "1")
                .param("deviceId", "2"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

        verifyNoInteractions(faasAgentService);
    }

    @Test
    void deploy_shouldReturn409WhenActiveInstanceAlreadyRunningOrIdle() throws Exception {
        Function function = createFunction(1L, "hello-python");
        Device device = createDevice(2L, "edge-1", true);
        FunctionInstance existing = createInstance(5L, device, function, "IDLE", true);

        when(functionRepository.findById(1L)).thenReturn(Optional.of(function));
        when(deviceRepository.findById(2L)).thenReturn(Optional.of(device));
        when(instanceRepository.findFirstByFunctionIdAndDeviceIdAndActiveTrue(1L, 2L))
            .thenReturn(Optional.of(existing));

        mockMvc.perform(post("/api/function-instances/deploy")
                .param("functionId", "1")
                .param("deviceId", "2"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));

        verifyNoInteractions(faasAgentService);
    }

    @Test
    void deploy_shouldReuseExistingInstanceWhenStatusIsMissingOrError() throws Exception {
        Function function = createFunction(1L, "hello-python");
        Device device = createDevice(2L, "edge-1", true);
        FunctionInstance existingMissing = createInstance(5L, device, function, "MISSING", true);

        when(functionRepository.findById(1L)).thenReturn(Optional.of(function));
        when(deviceRepository.findById(2L)).thenReturn(Optional.of(device));
        when(instanceRepository.findFirstByFunctionIdAndDeviceIdAndActiveTrue(1L, 2L))
            .thenReturn(Optional.of(existingMissing));
        when(faasAgentService.deployToAgent(device, function)).thenReturn("IDLE");
        when(instanceRepository.save(any(FunctionInstance.class))).thenAnswer(inv -> inv.getArgument(0));

        mockMvc.perform(post("/api/function-instances/deploy")
                .param("functionId", "1")
                .param("deviceId", "2"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(5))
            .andExpect(jsonPath("$.status").value("IDLE"));

        ArgumentCaptor<FunctionInstance> captor = ArgumentCaptor.forClass(FunctionInstance.class);
        verify(instanceRepository).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(existingMissing);
    }

    @Test
    void redeploy_shouldReturn200WhenExistsAnd404WhenMissing() throws Exception {
        Function function = createFunction(1L, "hello-python");
        Device device = createDevice(2L, "edge-1", true);
        FunctionInstance existing = createInstance(8L, device, function, "MISSING", false);

        when(instanceRepository.findById(8L)).thenReturn(Optional.of(existing));
        when(faasAgentService.deployToAgent(device, function)).thenReturn("IDLE");
        when(instanceRepository.save(any(FunctionInstance.class))).thenAnswer(inv -> inv.getArgument(0));

        mockMvc.perform(post("/api/function-instances/8/redeploy"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(true))
            .andExpect(jsonPath("$.status").value("IDLE"));

        when(instanceRepository.findById(99L)).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/function-instances/99/redeploy"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void delete_shouldSoftDeleteAndUndeployOrReturn500WhenNotFound() throws Exception {
        Function function = createFunction(1L, "hello-python");
        Device device = createDevice(2L, "edge-1", true);
        FunctionInstance existing = createInstance(12L, device, function, "IDLE", true);

        when(instanceRepository.findById(12L)).thenReturn(Optional.of(existing));

        mockMvc.perform(delete("/api/function-instances/12"))
            .andExpect(status().isNoContent());

        verify(faasAgentService).undeployFromAgent(device, function);
        verify(instanceRepository).save(existing);
        assertThat(existing.getActive()).isFalse();
        assertThat(existing.getStatus()).isEqualTo("STOPPED");

        when(instanceRepository.findById(404L)).thenReturn(Optional.empty());

        mockMvc.perform(delete("/api/function-instances/404"))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.status").value(500));
    }

    @Test
    void findByDeviceId_shouldSyncWithAgentAndReturnInstances() throws Exception {
        Function function = createFunction(1L, "hello-python");
        Device device = createDevice(2L, "edge-1", true);
        FunctionInstance instance = createInstance(15L, device, function, "IDLE", true);
        List<FunctionInstance> list = List.of(instance);

        when(instanceRepository.findByDeviceId(2L)).thenReturn(list);
        when(deviceRepository.findById(2L)).thenReturn(Optional.of(device));

        mockMvc.perform(get("/api/function-instances/device/2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(15))
            .andExpect(jsonPath("$[0].status").value("IDLE"));

        verify(faasAgentService).syncDeviceInstances(device, list);
    }

    private Function createFunction(Long id, String name) {
        Function function = new Function();
        ReflectionTestUtils.setField(function, "id", id);
        function.setName(name);
        function.setDockerImage("switchfaas/" + name + ":latest");
        function.setRuntime("Python 3.12");
        return function;
    }

    private Device createDevice(Long id, String name, boolean isFunctionHost) {
        Device device = new Device();
        ReflectionTestUtils.setField(device, "id", id);
        device.setName(name);
        device.setIpAddress("192.168.1.50");
        device.setIsFunctionHost(isFunctionHost);
        device.setActive(true);
        return device;
    }

    private FunctionInstance createInstance(Long id, Device device, Function function, String status, boolean active) {
        FunctionInstance instance = new FunctionInstance();
        ReflectionTestUtils.setField(instance, "id", id);
        instance.setDevice(device);
        instance.setFunction(function);
        instance.setStatus(status);
        instance.setActive(active);
        return instance;
    }
}
