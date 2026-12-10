package com.wengu.skill;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * skill 只依赖 common（决策 049 第 10 节）：它只管官方内容，用户的数据都在 knowledge。
 * 做法和 ReviewDependencyTest 一样，扫描源码中引用的 com.wengu.* 包。
 */
class SkillDependencyTest {

    private static final Path SKILL_SOURCES = Path.of("src", "main", "java", "com", "wengu", "skill");

    private static final Pattern WENGU_PACKAGE = Pattern.compile("com\\.wengu\\.(\\w+)");

    @Test
    void skill只依赖自己和common() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SKILL_SOURCES)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = WENGU_PACKAGE.matcher(Files.readString(file));
                while (m.find()) {
                    String module = m.group(1);
                    if (!module.equals("skill") && !module.equals("common")) {
                        violations.add(SKILL_SOURCES.relativize(file) + " 引用了 com.wengu." + module);
                    }
                }
            }
        }
        assertThat(violations).isEmpty();
    }
}
