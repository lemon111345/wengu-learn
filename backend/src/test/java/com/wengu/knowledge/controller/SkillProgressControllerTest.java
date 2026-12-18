package com.wengu.knowledge.controller;

import com.wengu.TestcontainersConfiguration;
import com.wengu.user.dto.RegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static com.wengu.TestCsrf.csrfToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 技能页的 HTTP 接口（#141）。统计规则在 SkillProgressServiceTest 中测。 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class SkillProgressControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    private MockHttpSession login;

    @BeforeEach
    void register() throws Exception {
        String username = "sk" + UUID.randomUUID().toString().substring(0, 8);
        login = (MockHttpSession) mockMvc.perform(post("/api/auth/register").with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(new RegisterRequest(username, "correct-horse-1", null, null))))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
    }

    @Test
    void 总览_不考虑_恢复() throws Exception {
        mockMvc.perform(get("/api/skills").session(login))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.progress.total").value(0))
                .andExpect(jsonPath("$.data.progress.counts.DIMMED").value(0))
                .andExpect(jsonPath("$.data.tiers[0].tier").value("REQUIRED"))
                .andExpect(jsonPath("$.data.tiers[0].skills[0].slug").value("java-basics"))
                .andExpect(jsonPath("$.data.project.name").value("项目经历"))
                .andExpect(jsonPath("$.data.ignored").isEmpty());

        mockMvc.perform(post("/api/skills/docker/ignore").session(login).with(csrfToken())).andExpect(status().isOk());
        mockMvc.perform(get("/api/skills").session(login))
                .andExpect(jsonPath("$.data.ignored[0].slug").value("docker"));

        mockMvc.perform(post("/api/skills/docker/restore").session(login).with(csrfToken())).andExpect(status().isOk());
        mockMvc.perform(get("/api/skills").session(login))
                .andExpect(jsonPath("$.data.ignored").isEmpty());
    }

    @Test
    void 详情_没有这个技能时404() throws Exception {
        mockMvc.perform(get("/api/skills/mysql").session(login))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tier").value("REQUIRED"))
                .andExpect(jsonPath("$.data.ignored").value(false))
                .andExpect(jsonPath("$.data.sections[0].slug").value("mysql.overview"));

        mockMvc.perform(get("/api/skills/frontend").session(login))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mockMvc.perform(post("/api/skills/project/ignore").session(login).with(csrfToken()))
                .andExpect(status().isNotFound());
    }

    /** map 和详情的 {slug} 在同一层，要走到技能图而不是“没有这个技能” */
    @Test
    void 技能图() throws Exception {
        mockMvc.perform(get("/api/skills/map").session(login))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.topicCount").value(0))
                .andExpect(jsonPath("$.data.nodes[0].slug").value("java-basics"))
                .andExpect(jsonPath("$.data.nodes[0].column").value(3.5))
                .andExpect(jsonPath("$.data.nodes[0].topics[0].state").value("EMPTY"))
                .andExpect(jsonPath("$.data.nodes[1].parent").value("java-basics"))
                .andExpect(jsonPath("$.data.links[0].from.skillName").isNotEmpty())
                .andExpect(jsonPath("$.data.links[0].connected").value(false));
    }

    /** bank 也和详情的 {slug} 在同一层（#198） */
    @Test
    void 题库() throws Exception {
        mockMvc.perform(get("/api/skills/bank").session(login))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templateCount").isNumber())
                .andExpect(jsonPath("$.data.checklist.core.notAdded").isNumber())
                .andExpect(jsonPath("$.data.tiers[0].tier").value("REQUIRED"))
                .andExpect(jsonPath("$.data.tiers[0].skills[0].slug").value("java-basics"))
                .andExpect(jsonPath("$.data.tiers[0].skills[0].ignored").value(false))
                .andExpect(jsonPath("$.data.tiers[0].skills[0].preview[0]").isNotEmpty());
    }

    @Test
    void 没登录时401() throws Exception {
        mockMvc.perform(get("/api/skills")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/skills/map")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/skills/bank")).andExpect(status().isUnauthorized());
    }
}
