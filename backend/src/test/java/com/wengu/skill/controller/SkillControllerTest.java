package com.wengu.skill.controller;

import com.wengu.common.config.SecurityConfig;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 图谱接口（#140）：读真实的内容，只测接口的形状和要求登录 */
@WebMvcTest(SkillController.class)
@Import({SecurityConfig.class, SkillService.class})
class SkillControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void 返回图谱和技能() throws Exception {
        mockMvc.perform(get("/api/skill-graph").with(user("someone")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Java 后端（校招 / 实习）"))
                .andExpect(jsonPath("$.data.skills[0].slug").value("java-basics"))
                .andExpect(jsonPath("$.data.skills[0].domain").value("Java"))
                .andExpect(jsonPath("$.data.skills[0].tier").value("REQUIRED"))
                .andExpect(jsonPath("$.data.skills[0].topics[0].name").value("总览"))
                .andExpect(jsonPath("$.data.skills[0].row").value(0))
                .andExpect(jsonPath("$.data.links[0].why").isNotEmpty());
    }

    @Test
    void 没登录时不能访问() throws Exception {
        mockMvc.perform(get("/api/skill-graph"))
                .andExpect(status().isUnauthorized());
    }
}
