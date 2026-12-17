package com.wengu.knowledge.controller;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.service.KnowledgePointService;
import com.wengu.skill.dto.Template;
import com.wengu.skill.service.SkillService;
import com.wengu.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.wengu.TestCsrf.csrfToken;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 官方题有更新的 HTTP 接口（#189）：路径、参数和返回的字段名。规则在 TemplateUpdateServiceTest 中测 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TemplateUpdateControllerTest {

    private static final String SLUG = "redis.why-fast";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private KnowledgePointService knowledgePointService;

    @Autowired
    private KnowledgePointMapper knowledgePointMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private SkillService skillService;

    @Test
    void 查看_确认_没有登录时401() throws Exception {
        String username = "tu" + UUID.randomUUID().toString().substring(0, 8);
        MockHttpSession login = (MockHttpSession) mockMvc.perform(post("/api/auth/register").with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(new RegisterRequest(username, "correct-horse-1", null, null))))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
        long userId = jdbc.queryForObject("SELECT id FROM `user` WHERE username = ?", Long.class, username);
        long kpId = knowledgePointService.create(userId, null, List.of(new KnowledgePointService.NewKnowledgePoint(
                KnowledgePointType.MECHANISM, "旧标题", "旧要点", null))).getFirst();
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getTemplateSlug, SLUG).set(KnowledgePoint::getTemplateVersion, 1)
                .eq(KnowledgePoint::getId, kpId));
        Template t = skillService.findTemplate(SLUG).orElseThrow();
        doReturn(Optional.of(new Template(t.skill(), SLUG, 2, t.status(), t.depth(), t.topic(), t.type(), "新标题",
                "新要点", t.sources(), List.of("改正了默认值")))).when(skillService).findTemplate(SLUG);

        mockMvc.perform(get("/api/template-updates").session(login))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].kpId").value(kpId))
                .andExpect(jsonPath("$.data[0].title").value("旧标题"))
                .andExpect(jsonPath("$.data[0].summary").value("旧要点"))
                .andExpect(jsonPath("$.data[0].template.version").value(2))
                .andExpect(jsonPath("$.data[0].template.summary").value("新要点"))
                .andExpect(jsonPath("$.data[0].changes[0]").value("改正了默认值"))
                .andExpect(jsonPath("$.data[0].suggested").value("REPLACE"));

        String body = "{\"items\":[{\"kpId\":" + kpId + ",\"version\":2,\"decision\":\"REPLACE\"}]}";
        mockMvc.perform(post("/api/template-updates/confirm").session(login).with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(post("/api/template-updates/confirm").session(login).with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/template-updates/confirm").session(login).with(csrfToken()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/template-updates")).andExpect(status().isUnauthorized());
    }
}
