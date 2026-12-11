package com.wengu.knowledge.controller;

import com.wengu.common.context.CurrentUser;
import com.wengu.common.result.Result;
import com.wengu.knowledge.dto.SkillDetail;
import com.wengu.knowledge.dto.SkillOverview;
import com.wengu.knowledge.service.SkillProgressService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 技能页（#141，决策 059）。放在 knowledge：统计的是用户的知识点；官方图谱本身在 skill 的 /api/skill-graph。
 */
@RestController
@RequestMapping("/api/skills")
public class SkillProgressController {

    private final SkillProgressService skillProgressService;
    private final CurrentUser currentUser;

    public SkillProgressController(SkillProgressService skillProgressService, CurrentUser currentUser) {
        this.skillProgressService = skillProgressService;
        this.currentUser = currentUser;
    }

    /** 技能总览：汇总、分三档的技能、项目经历、其他、不考虑的技能，各带各状态的数量。 */
    @GetMapping
    public Result<SkillOverview> overview() {
        return Result.ok(skillProgressService.overview(currentUser.id()));
    }

    /** 技能详情，题目按主题分节。slug 也可以是 project、other；没有这个技能时 404。 */
    @GetMapping("/{slug}")
    public Result<SkillDetail> detail(@PathVariable String slug) {
        return Result.ok(skillProgressService.detail(currentUser.id(), slug));
    }

    /** 不考虑这个技能，只能是官方技能，其他的 404。 */
    @PostMapping("/{slug}/ignore")
    public Result<Void> ignore(@PathVariable String slug) {
        skillProgressService.ignore(currentUser.id(), slug);
        return Result.ok();
    }

    /** 恢复不考虑的技能。 */
    @PostMapping("/{slug}/restore")
    public Result<Void> restore(@PathVariable String slug) {
        skillProgressService.restore(currentUser.id(), slug);
        return Result.ok();
    }
}
