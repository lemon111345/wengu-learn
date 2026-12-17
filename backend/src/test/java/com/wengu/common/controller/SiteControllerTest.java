package com.wengu.common.controller;

import com.wengu.common.config.SecurityConfig;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 网站信息（#192）：不登录就能读，没有配置备案号时为 null */
@WebMvcTest(SiteController.class)
@Import(SecurityConfig.class)
class SiteControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void 默认没有备案号() throws Exception {
        mockMvc.perform(get("/api/site"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.icpNumber").isEmpty());
    }

    @Nested
    @TestPropertySource(properties = "wengu.site.icp-number= 京ICP备00000000号-1 ")
    class 配置了备案号 {

        @Test
        void 去掉首尾空白后返回() throws Exception {
            mockMvc.perform(get("/api/site"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.icpNumber").value("京ICP备00000000号-1"));
        }
    }
}
