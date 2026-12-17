package com.wengu.knowledge.controller;

import com.wengu.common.context.CurrentUser;
import com.wengu.common.result.Result;
import com.wengu.knowledge.dto.ConfirmUpdatesRequest;
import com.wengu.knowledge.dto.TemplateUpdate;
import com.wengu.knowledge.service.TemplateUpdateService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 加入过的官方题有更新（#189，决策 064） */
@RestController
@RequestMapping("/api/template-updates")
public class TemplateUpdateController {

    private final TemplateUpdateService updateService;
    private final CurrentUser currentUser;

    public TemplateUpdateController(TemplateUpdateService updateService, CurrentUser currentUser) {
        this.updateService = updateService;
        this.currentUser = currentUser;
    }

    /** 还没处理的更新；没有时为空。 */
    @GetMapping
    public Result<List<TemplateUpdate>> pending() {
        return Result.ok(updateService.pending(currentUser.id()));
    }

    /** 换成官方的，或者保持自己的。返回还剩下的；有一道对不上现在的情况就返回 409，都不执行。 */
    @PostMapping("/confirm")
    public Result<List<TemplateUpdate>> confirm(@RequestBody(required = false) ConfirmUpdatesRequest request) {
        return Result.ok(updateService.confirm(currentUser.id(), request));
    }
}
