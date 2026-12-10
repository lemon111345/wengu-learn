package com.wengu.skill.controller;

import com.wengu.common.result.Result;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.service.SkillService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 官方图谱（#140，决策 049）。知识库的技能筛选、详情里的技能下拉框用它把 slug 显示成名字。
 * 要求登录，但和当前用户无关：官方内容是全局的。
 */
@RestController
public class SkillController {

    private final SkillService skillService;

    public SkillController(SkillService skillService) {
        this.skillService = skillService;
    }

    /** 图谱和全部技能（领域、档位、说明、主题），按图谱里的顺序 */
    @GetMapping("/api/skill-graph")
    public Result<SkillGraph> graph() {
        return Result.ok(skillService.graph());
    }
}
