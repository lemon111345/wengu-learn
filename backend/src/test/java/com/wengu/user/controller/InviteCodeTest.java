package com.wengu.user.controller;

import com.wengu.TestcontainersConfiguration;
import com.wengu.user.dto.LoginRequest;
import com.wengu.user.dto.RegisterRequest;
import com.wengu.user.entity.User;
import com.wengu.user.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

import static com.wengu.TestCsrf.csrfToken;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 部署时用 WENGU_INVITE_CODE 要求了邀请码（#194）。配置不同，要单独启动一个 Spring 上下文。 */
@SpringBootTest(properties = "wengu.auth.invite-code=Friends-2026")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class InviteCodeTest {

    private static final String PASSWORD = "correct-horse-1";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void 告诉注册页要邀请码但不返回邀请码() throws Exception {
        mockMvc.perform(get("/api/auth/registration"))
                .andExpect(jsonPath("$.data.open").value(true))
                .andExpect(jsonPath("$.data.inviteRequired").value(true))
                .andExpect(content().string(not(containsString("Friends-2026"))));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Friends-2025", "friends-2026", "Friends-2026x"})
    void 没填或填错时注册不了(String code) throws Exception {
        register(newUsername(), code)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVITE_CODE_INVALID"));
    }

    @Test
    void 没有邀请码时试探不出用户名是否被占用() throws Exception {
        String taken = newUsername();
        insertUser(taken);

        register(taken, "wrong")
                .andExpect(jsonPath("$.code").value("INVITE_CODE_INVALID"));
    }

    @Test
    void 填对了能注册_复制时带上的空格不算错() throws Exception {
        String friend = newUsername();

        register(friend, " Friends-2026 ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(friend));
    }

    @Test
    void 已有用户登录不需要邀请码() throws Exception {
        String existing = newUsername();
        insertUser(existing);

        mockMvc.perform(post("/api/auth/login").with(csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(new LoginRequest(existing, PASSWORD))))
                .andExpect(status().isOk());
    }

    /** 几个测试类共用一个数据库，用户名不能重复 */
    private static String newUsername() {
        return "u_" + UUID.randomUUID().toString().substring(0, 12);
    }

    private ResultActions register(String username, String code) throws Exception {
        return mockMvc.perform(post("/api/auth/register").with(csrfToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(new RegisterRequest(username, PASSWORD, null, code))));
    }

    private void insertUser(String username) {
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setCreatedAt(Instant.now());
        userMapper.insert(user);
    }
}
