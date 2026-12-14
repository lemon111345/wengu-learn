package com.wengu.knowledge.controller;

import com.wengu.TestcontainersConfiguration;
import com.wengu.user.dto.RegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static com.wengu.TestCsrf.csrfToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 加入官方题的 HTTP 接口（#144）：路径、参数和返回的字段名。规则在 TemplateAdoptionServiceTest 中测。
 * 新注册的用户一道题都没有，不会调用模型；线程池换成同步的，发起之后马上就有结果。
 */
@SpringBootTest(properties = "wengu.content.show-drafts=true")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TemplateAdoptionControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @TestBean(name = "templateAdoptionExecutor")
    private TaskExecutor testExecutor;

    static TaskExecutor testExecutor() {
        return new SyncTaskExecutor();
    }

    private MockHttpSession login;

    @BeforeEach
    void register() throws Exception {
        String username = "ta" + UUID.randomUUID().toString().substring(0, 8);
        login = (MockHttpSession) mockMvc.perform(post("/api/auth/register").with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(new RegisterRequest(username, "correct-horse-1", null))))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
    }

    @Test
    void 发起_查看_确认() throws Exception {
        String body = mockMvc.perform(post("/api/template-adoptions").session(login).with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"skill\":\"redis\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skill").value("redis"))
                .andReturn().getResponse().getContentAsString();
        long id = jsonMapper.readTree(body).at("/data/id").asLong();

        mockMvc.perform(get("/api/template-adoptions/" + id).session(login))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.matched").isEmpty())
                .andExpect(jsonPath("$.data.added[0].template.slug").value("redis.why-fast"))
                .andExpect(jsonPath("$.data.added[0].template.depth").value("MAIN"))
                .andExpect(jsonPath("$.data.added[0].template.sources[0].url").isNotEmpty())
                .andExpect(jsonPath("$.data.added[0].existing").isEmpty())
                .andExpect(jsonPath("$.data.added[0].missing").isEmpty());
        mockMvc.perform(get("/api/template-adoptions").session(login))
                .andExpect(jsonPath("$.data[0].id").value(id));

        mockMvc.perform(post("/api/template-adoptions/" + id + "/confirm").session(login).with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decisions\":{\"redis.why-fast\":\"SKIPPED\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.added[0].decision").value("SKIPPED"))
                .andExpect(jsonPath("$.data.added[1].decision").value("ADDED"));
        mockMvc.perform(get("/api/template-adoptions").session(login))
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(post("/api/template-adoptions/" + id + "/confirm").session(login).with(csrfToken()))
                .andExpect(status().isConflict());
    }

    @Test
    void 不传技能是必会清单_没有这个技能时400() throws Exception {
        mockMvc.perform(post("/api/template-adoptions").session(login).with(csrfToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skill").isEmpty())
                .andExpect(jsonPath("$.data.added[0].template.slug").isNotEmpty());

        mockMvc.perform(post("/api/template-adoptions").session(login).with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"skill\":\"frontend\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/template-adoptions/999999999").session(login))
                .andExpect(status().isNotFound());
    }
}
