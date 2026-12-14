package com.wengu.knowledge.controller;

import com.wengu.common.context.CurrentUser;
import com.wengu.common.result.Result;
import com.wengu.knowledge.dto.ConfirmAdoptionRequest;
import com.wengu.knowledge.dto.StartAdoptionRequest;
import com.wengu.knowledge.dto.TemplateAdoptionView;
import com.wengu.knowledge.service.TemplateAdoptionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 加入官方题（#144，决策 061） */
@RestController
@RequestMapping("/api/template-adoptions")
public class TemplateAdoptionController {

    private final TemplateAdoptionService adoptionService;
    private final CurrentUser currentUser;

    public TemplateAdoptionController(TemplateAdoptionService adoptionService, CurrentUser currentUser) {
        this.adoptionService = adoptionService;
        this.currentUser = currentUser;
    }

    /** 开始判断哪些官方题已经有了。在后台执行，立即返回 status 为 RUNNING 的一次加入，前端轮询 GET。不传 skill 是整份必会清单。 */
    @PostMapping
    public Result<TemplateAdoptionView> start(@RequestBody(required = false) StartAdoptionRequest request) {
        return Result.ok(adoptionService.start(currentUser.id(), request == null ? null : request.skill()));
    }

    /** 还没确认的，新的在前。 */
    @GetMapping
    public Result<List<TemplateAdoptionView>> unconfirmed() {
        return Result.ok(adoptionService.unconfirmed(currentUser.id()));
    }

    @GetMapping("/{id}")
    public Result<TemplateAdoptionView> get(@PathVariable long id) {
        return Result.ok(adoptionService.get(currentUser.id(), id));
    }

    /** 确认：已经有了的关联上，没有的加入待学。结果过时的返回 409，要重新判断。 */
    @PostMapping("/{id}/confirm")
    public Result<TemplateAdoptionView> confirm(@PathVariable long id,
                                                @RequestBody(required = false) ConfirmAdoptionRequest request) {
        return Result.ok(adoptionService.confirm(currentUser.id(), id, request));
    }
}
