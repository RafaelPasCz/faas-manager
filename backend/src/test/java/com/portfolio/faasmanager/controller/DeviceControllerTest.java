package com.portfolio.faasmanager.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.portfolio.faasmanager.dto.DeviceMetricsDTO;
import com.portfolio.faasmanager.exception.GlobalExceptionHandler;
import com.portfolio.faasmanager.model.Device;
import com.portfolio.faasmanager.model.FunctionInstance;
import com.portfolio.faasmanager.repository.DeviceRepository;
import com.portfolio.faasmanager.repository.FunctionInstanceRepository;
import com.portfolio.faasmanager.service.PrometheusService;

@ExtendWith(MockitoExtension.class)
class DeviceControllerTest {

    @Mock
    private DeviceRepository deviceRepository;

    @Mock
    private PrometheusService prometheusService;

    @Mock
    private FunctionInstanceRepository instanceRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        DeviceController controller = new DeviceController(
            deviceRepository,
            prometheusService,
            instanceRepository
        );
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }

    @Test
    void createNewDevice_shouldTrimFieldsAndReturn201() throws Exception {
        when(deviceRepository.existsByNameAndActiveTrue("edge-node-1")).thenReturn(false);
        when(deviceRepository.existsByIpAddressAndActiveTrue("192.168.100.10")).thenReturn(false);
        when(deviceRepository.save(any(Device.class))).thenAnswer(inv -> {
            Device saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 1L);
            return saved;
        });

        String payload = """
            {"name":"  edge-node-1  ","ipAddress":" 192.168.100.10 ","isFunctionHost":true}
            """;

        mockMvc.perform(post("/api/devices")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.name").value("edge-node-1"))
            .andExpect(jsonPath("$.ipAddress").value("192.168.100.10"));
    }

    @Test
    void createNewDevice_shouldReturn400WhenNameBlankOrIpInvalid() throws Exception {
        mockMvc.perform(post("/api/devices")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"   \",\"ipAddress\":\"192.168.1.10\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

        when(deviceRepository.existsByNameAndActiveTrue("edge-invalid-ip")).thenReturn(false);

        mockMvc.perform(post("/api/devices")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"edge-invalid-ip\",\"ipAddress\":\"999.1.1.1\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void createNewDevice_shouldReturn409WhenNameOrIpDuplicatesActiveDevice() throws Exception {
        when(deviceRepository.existsByNameAndActiveTrue("edge-1")).thenReturn(true);

        mockMvc.perform(post("/api/devices")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"edge-1\",\"ipAddress\":\"192.168.1.10\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));

        when(deviceRepository.existsByNameAndActiveTrue("edge-2")).thenReturn(false);
        when(deviceRepository.existsByIpAddressAndActiveTrue("192.168.1.10")).thenReturn(true);

        mockMvc.perform(post("/api/devices")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"edge-2\",\"ipAddress\":\"192.168.1.10\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void deleteDevice_shouldSoftDeleteDeviceAndAllHostedInstances() throws Exception {
        Device device = new Device();
        ReflectionTestUtils.setField(device, "id", 3L);
        device.setName("edge-3");
        device.setActive(true);

        FunctionInstance inst1 = new FunctionInstance();
        inst1.setActive(true);
        FunctionInstance inst2 = new FunctionInstance();
        inst2.setActive(true);
        List<FunctionInstance> hosted = List.of(inst1, inst2);

        when(deviceRepository.findById(3L)).thenReturn(Optional.of(device));
        when(instanceRepository.findByDeviceId(3L)).thenReturn(hosted);

        mockMvc.perform(delete("/api/devices/3"))
            .andExpect(status().isNoContent());

        assertThat(device.getActive()).isFalse();
        assertThat(inst1.getActive()).isFalse();
        assertThat(inst2.getActive()).isFalse();
        verify(deviceRepository).save(device);
        verify(instanceRepository).saveAll(hosted);
    }

    @Test
    void getDeviceMetrics_shouldReturnCpuAndRam() throws Exception {
        when(prometheusService.getMetrics(4L)).thenReturn(new DeviceMetricsDTO(19.7, 54.3));

        mockMvc.perform(get("/api/devices/4/metrics"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.cpu").value(19.7))
            .andExpect(jsonPath("$.ram").value(54.3));
    }

    @Test
    void findById_shouldReturn404WhenDeviceDoesNotExist() throws Exception {
        when(deviceRepository.findById(404L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/devices/404"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.error").value("Recurso não encontrado"));
    }
}
