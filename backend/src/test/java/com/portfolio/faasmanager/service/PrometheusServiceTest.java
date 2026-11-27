package com.portfolio.faasmanager.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import com.portfolio.faasmanager.dto.DeviceMetricsDTO;
import com.portfolio.faasmanager.exception.AttributeException;
import com.portfolio.faasmanager.exception.ResourceNotFoundException;
import com.portfolio.faasmanager.model.Device;
import com.portfolio.faasmanager.repository.DeviceRepository;

@ExtendWith(MockitoExtension.class)
class PrometheusServiceTest {

    @Mock
    private DeviceRepository deviceRepository;

    @Mock
    private RestTemplate restTemplate;

    private PrometheusService prometheusService;

    @BeforeEach
    void setUp() {
        prometheusService = new PrometheusService(deviceRepository, restTemplate);
    }

    @Test
    void getMetrics_shouldCollectCpuAndRamFromSelfPrometheusHostAndNormalizeScheme() {
        Device device = new Device();
        ReflectionTestUtils.setField(device, "id", 1L);
        device.setName("prom-node");
        device.setIpAddress("192.168.1.5");
        device.setIsPrometheusHost(true);
        device.setPrometheusUrl("192.168.1.5:9090/");

        when(deviceRepository.findById(1L)).thenReturn(Optional.of(device));
        when(restTemplate.getForObject(
            eq("http://192.168.1.5:9090/api/v1/query?query={query}"),
            eq(String.class),
            contains("node_cpu_seconds_total")
        )).thenReturn(prometheusMetricJson("23.5"));

        when(restTemplate.getForObject(
            eq("http://192.168.1.5:9090/api/v1/query?query={query}"),
            eq(String.class),
            contains("node_memory_MemAvailable_bytes")
        )).thenReturn(prometheusMetricJson("48.2"));

        DeviceMetricsDTO metrics = prometheusService.getMetrics(1L);

        assertThat(metrics.getCpu()).isEqualTo(23.5);
        assertThat(metrics.getRam()).isEqualTo(48.2);
    }

    @Test
    void getMetrics_shouldUseAssociatedPrometheusHostAndRewriteLoopbackAlias() {
        ReflectionTestUtils.setField(prometheusService, "hostLoopbackAlias", "host.docker.internal");

        Device worker = new Device();
        ReflectionTestUtils.setField(worker, "id", 2L);
        worker.setName("edge-worker");
        worker.setIpAddress("192.168.1.20");
        worker.setIsPrometheusHost(false);
        worker.setPrometheusHostId(10L);

        Device promHost = new Device();
        ReflectionTestUtils.setField(promHost, "id", 10L);
        promHost.setName("prom-master");
        promHost.setIsPrometheusHost(true);
        promHost.setPrometheusUrl("http://localhost:9090");

        when(deviceRepository.findById(2L)).thenReturn(Optional.of(worker));
        when(deviceRepository.findById(10L)).thenReturn(Optional.of(promHost));

        when(restTemplate.getForObject(
            eq("http://host.docker.internal:9090/api/v1/query?query={query}"),
            eq(String.class),
            contains("node_cpu_seconds_total")
        )).thenReturn(prometheusMetricJson("15.0"));

        when(restTemplate.getForObject(
            eq("http://host.docker.internal:9090/api/v1/query?query={query}"),
            eq(String.class),
            contains("node_memory_MemAvailable_bytes")
        )).thenReturn(prometheusMetricJson("61.4"));

        DeviceMetricsDTO metrics = prometheusService.getMetrics(2L);

        assertThat(metrics.getCpu()).isEqualTo(15.0);
        assertThat(metrics.getRam()).isEqualTo(61.4);
    }

    @Test
    void getMetrics_shouldFallbackAcrossCandidatesAndReturnZerosWhenAllEmpty() {
        Device device = new Device();
        ReflectionTestUtils.setField(device, "id", 3L);
        device.setName("edge-fallback");
        device.setIpAddress("192.168.1.30");
        device.setNodeExporterUrl("http://exporter.local:9200");
        device.setIsPrometheusHost(true);
        device.setPrometheusUrl("http://192.168.1.30:9090");

        when(deviceRepository.findById(3L)).thenReturn(Optional.of(device));

        String emptyJson = "{\"status\":\"success\",\"data\":{\"result\":[]}}";
        when(restTemplate.getForObject(anyString(), eq(String.class), contains("192.168.1.30:9100")))
            .thenReturn(emptyJson);

        when(restTemplate.getForObject(anyString(), eq(String.class), contains("exporter.local:9200")))
            .thenAnswer(invocation -> {
                String query = invocation.getArgument(2, String.class);
                if (query.contains("node_cpu_seconds_total")) {
                    return prometheusMetricJson("34.8");
                }
                return prometheusMetricJson("72.1");
            });

        DeviceMetricsDTO fallbackMetrics = prometheusService.getMetrics(3L);
        assertThat(fallbackMetrics.getCpu()).isEqualTo(34.8);
        assertThat(fallbackMetrics.getRam()).isEqualTo(72.1);

        when(restTemplate.getForObject(anyString(), eq(String.class), anyString()))
            .thenReturn(emptyJson);

        DeviceMetricsDTO emptyMetrics = prometheusService.getMetrics(3L);
        assertThat(emptyMetrics.getCpu()).isEqualTo(0.0);
        assertThat(emptyMetrics.getRam()).isEqualTo(0.0);
    }

    @Test
    void getMetrics_shouldThrowNotFoundWhenDeviceOrPrometheusHostDoesNotExist() {
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> prometheusService.getMetrics(99L))
            .isInstanceOf(ResourceNotFoundException.class);

        Device worker = new Device();
        ReflectionTestUtils.setField(worker, "id", 4L);
        worker.setIsPrometheusHost(false);
        worker.setPrometheusHostId(500L);

        when(deviceRepository.findById(4L)).thenReturn(Optional.of(worker));
        when(deviceRepository.findById(500L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> prometheusService.getMetrics(4L))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("Host Prometheus associado");

        verifyNoInteractions(restTemplate);
    }

    @Test
    void getMetrics_shouldThrowAttributeExceptionWhenPrometheusUrlOrHostAssociationIsMissing() {
        Device promHostWithoutUrl = new Device();
        ReflectionTestUtils.setField(promHostWithoutUrl, "id", 5L);
        promHostWithoutUrl.setIsPrometheusHost(true);
        promHostWithoutUrl.setPrometheusUrl("  ");

        when(deviceRepository.findById(5L)).thenReturn(Optional.of(promHostWithoutUrl));

        assertThatThrownBy(() -> prometheusService.getMetrics(5L))
            .isInstanceOf(AttributeException.class);

        Device deviceWithoutPromHost = new Device();
        ReflectionTestUtils.setField(deviceWithoutPromHost, "id", 6L);
        deviceWithoutPromHost.setIsPrometheusHost(false);
        deviceWithoutPromHost.setPrometheusHostId(null);

        when(deviceRepository.findById(6L)).thenReturn(Optional.of(deviceWithoutPromHost));

        assertThatThrownBy(() -> prometheusService.getMetrics(6L))
            .isInstanceOf(AttributeException.class);

        verifyNoInteractions(restTemplate);
    }

    private String prometheusMetricJson(String value) {
        return """
            {"status":"success","data":{"resultType":"vector","result":[{"value":[1700000000,"%s"]}]}}
            """.formatted(value);
    }
}
