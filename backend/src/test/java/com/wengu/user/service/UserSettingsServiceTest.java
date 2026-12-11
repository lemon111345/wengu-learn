package com.wengu.user.service;

import com.wengu.TestcontainersConfiguration;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.user.dto.SettingsView;
import com.wengu.user.dto.UpdateSettingsRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class UserSettingsServiceTest {

    @Autowired
    private UserSettingsService settingsService;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * 测试共用一个数据库，每个测试前把用户 1 的设置恢复成默认值。
     * 空库上 V7 删掉了默认用户和它的设置（决策 017），没有时先插入一行。
     */
    @BeforeEach
    void restoreDefaults() {
        jdbc.update("INSERT IGNORE INTO user_settings (user_id, daily_new_limit, timezone, day_start_hour)"
                + " VALUES (1, 3, 'Asia/Shanghai', 4)");
        settingsService.update(1, new UpdateSettingsRequest("Asia/Shanghai", 4, 3, "老师"));
    }

    @Test
    void 读取用户的设置() {
        assertThat(settingsService.get(1)).isEqualTo(new SettingsView("Asia/Shanghai", 4, 3, "老师"));
    }

    @Test
    void 修改称呼时去掉首尾空格_其他字段不变() {
        SettingsView updated = settingsService.update(1, new UpdateSettingsRequest(null, null, null, "  小明  "));

        assertThat(updated).isEqualTo(new SettingsView("Asia/Shanghai", 4, 3, "小明"));
        assertThat(settingsService.get(1)).isEqualTo(updated);
    }

    @Test
    void 不传称呼时不变() {
        settingsService.update(1, new UpdateSettingsRequest(null, null, null, "小明"));

        settingsService.update(1, new UpdateSettingsRequest(null, null, 5));

        assertThat(settingsService.get(1).teacherName()).isEqualTo("小明");
    }

    @Test
    void 清空称呼时恢复成老师() {
        settingsService.update(1, new UpdateSettingsRequest(null, null, null, "小明"));

        assertThat(settingsService.update(1, new UpdateSettingsRequest(null, null, null, "   ")).teacherName())
                .isEqualTo(UserSettingsService.DEFAULT_TEACHER_NAME);
    }

    @Test
    void 称呼按字数算_表情也算一个字() {
        String tenEmoji = "😀".repeat(10);

        assertThat(settingsService.update(1, new UpdateSettingsRequest(null, null, null, tenEmoji)).teacherName())
                .isEqualTo(tenEmoji);
    }

    @Test
    void 称呼太长或带换行时返回400且不修改() {
        assertBadRequest(new UpdateSettingsRequest(null, null, null, "一二三四五六七八九十多"));
        assertBadRequest(new UpdateSettingsRequest(null, null, null, "小\n明"));
        assertBadRequest(new UpdateSettingsRequest(null, null, null, "小\t明"));

        assertThat(settingsService.get(1).teacherName()).isEqualTo("老师");
    }

    @Test
    void 只修改传了的字段() {
        SettingsView updated = settingsService.update(1, new UpdateSettingsRequest(null, null, 5));

        assertThat(updated).isEqualTo(new SettingsView("Asia/Shanghai", 4, 5, "老师"));
        assertThat(settingsService.get(1)).isEqualTo(updated);

        settingsService.update(1, new UpdateSettingsRequest(" America/New_York ", 0, null));
        assertThat(settingsService.get(1)).isEqualTo(new SettingsView("America/New_York", 0, 5, "老师"));
    }

    @Test
    void 边界值可以保存() {
        settingsService.update(1, new UpdateSettingsRequest(null, 23, 0));
        assertThat(settingsService.get(1)).isEqualTo(new SettingsView("Asia/Shanghai", 23, 0, "老师"));

        settingsService.update(1, new UpdateSettingsRequest(null, null, UserSettingsService.MAX_DAILY_NEW_LIMIT));
        assertThat(settingsService.get(1).dailyNewLimit()).isEqualTo(UserSettingsService.MAX_DAILY_NEW_LIMIT);
    }

    @Test
    void 不合法的值返回400且不修改() {
        assertBadRequest(new UpdateSettingsRequest("Mars/Olympus", null, null));
        assertBadRequest(new UpdateSettingsRequest(null, 24, null));
        assertBadRequest(new UpdateSettingsRequest(null, -1, null));
        assertBadRequest(new UpdateSettingsRequest(null, null, -1));
        assertBadRequest(new UpdateSettingsRequest(null, null, UserSettingsService.MAX_DAILY_NEW_LIMIT + 1));
        // 一个字段不合法时，同一请求中合法的字段也不保存
        assertBadRequest(new UpdateSettingsRequest(null, 5, 99));

        assertThat(settingsService.get(1)).isEqualTo(new SettingsView("Asia/Shanghai", 4, 3, "老师"));
    }

    @Test
    void 不考虑的技能_标了能恢复_改别的设置不影响它() {
        jdbc.update("UPDATE user_settings SET ignored_skills = NULL WHERE user_id = 1");
        assertThat(settingsService.ignoredSkills(1)).isEmpty();

        settingsService.ignoreSkill(1, "git");
        settingsService.ignoreSkill(1, "docker");
        settingsService.ignoreSkill(1, "git");
        settingsService.update(1, new UpdateSettingsRequest(null, null, 5));
        assertThat(settingsService.ignoredSkills(1)).containsExactlyInAnyOrder("git", "docker");

        settingsService.restoreSkill(1, "git");
        settingsService.restoreSkill(1, "linux");
        assertThat(settingsService.ignoredSkills(1)).containsExactly("docker");
        settingsService.restoreSkill(1, "docker");
        assertThat(settingsService.ignoredSkills(1)).isEmpty();
    }

    private void assertBadRequest(UpdateSettingsRequest request) {
        assertThatThrownBy(() -> settingsService.update(1, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }
}
