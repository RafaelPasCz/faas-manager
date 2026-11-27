package com.portfolio.faasmanager.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import com.portfolio.faasmanager.exception.GlobalExceptionHandler;
import com.portfolio.faasmanager.model.Function;
import com.portfolio.faasmanager.repository.FunctionRepository;

@ExtendWith(MockitoExtension.class)
class FunctionControllerTest {

    @Mock
    private FunctionRepository functionRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        FunctionController controller = new FunctionController(functionRepository);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }

    @Test
    void createFunction_shouldTrimNameAndReturn201() throws Exception {
        when(functionRepository.existsByNameAndActiveTrue("hello-python")).thenReturn(false);
        when(functionRepository.save(any(Function.class))).thenAnswer(inv -> {
            Function saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 1L);
            return saved;
        });

        String payload = """
            {"name":"  hello-python  ","dockerImage":"switchfaas/hello-python:latest","runtime":"Python 3.12"}
            """;

        mockMvc.perform(post("/api/function")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.name").value("hello-python"))
            .andExpect(jsonPath("$.dockerImage").value("switchfaas/hello-python:latest"));
    }

    @Test
    void createFunction_shouldReturn400WhenNameBlankAnd409WhenDuplicate() throws Exception {
        mockMvc.perform(post("/api/function")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"   \",\"dockerImage\":\"img:latest\",\"runtime\":\"Python 3.12\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

        when(functionRepository.existsByNameAndActiveTrue("hello-python")).thenReturn(true);

        mockMvc.perform(post("/api/function")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"hello-python\",\"dockerImage\":\"img:latest\",\"runtime\":\"Python 3.12\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void updateFunction_shouldUpdateFieldsOrReturn404Or409() throws Exception {
        Function existing = new Function();
        ReflectionTestUtils.setField(existing, "id", 2L);
        existing.setName("old-name");
        existing.setDockerImage("old:1.0");
        existing.setRuntime("Python 3.11");

        when(functionRepository.existsByNameAndActiveTrueAndIdNot("new-name", 2L)).thenReturn(false);
        when(functionRepository.findById(2L)).thenReturn(Optional.of(existing));
        when(functionRepository.save(any(Function.class))).thenAnswer(inv -> inv.getArgument(0));

        String updatePayload = """
            {"name":"  new-name  ","dockerImage":"new:2.0","runtime":"Python 3.12"}
            """;

        mockMvc.perform(put("/api/function/2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(updatePayload))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("new-name"))
            .andExpect(jsonPath("$.dockerImage").value("new:2.0"))
            .andExpect(jsonPath("$.runtime").value("Python 3.12"));

        when(functionRepository.existsByNameAndActiveTrueAndIdNot("other-name", 99L)).thenReturn(false);
        when(functionRepository.findById(99L)).thenReturn(Optional.empty());

        mockMvc.perform(put("/api/function/99")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"other-name\"}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404));

        when(functionRepository.existsByNameAndActiveTrueAndIdNot("taken-name", 2L)).thenReturn(true);

        mockMvc.perform(put("/api/function/2")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"taken-name\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void deleteFunction_shouldPerformSoftDeleteAndReturn204() throws Exception {
        Function existing = new Function();
        ReflectionTestUtils.setField(existing, "id", 5L);
        existing.setName("hello-python");
        existing.setActive(true);

        when(functionRepository.findById(5L)).thenReturn(Optional.of(existing));

        mockMvc.perform(delete("/api/function/5"))
            .andExpect(status().isNoContent());

        assertThat(existing.getActive()).isFalse();
        verify(functionRepository).save(existing);
    }
}
