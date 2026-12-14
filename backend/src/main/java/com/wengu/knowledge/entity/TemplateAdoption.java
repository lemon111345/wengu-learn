package com.wengu.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import java.time.Instant;
import java.util.List;

/**
 * 一次加入官方题（#144，决策 061），对应 template_adoption 表（V24）。
 * 判断结果先存在这里，用户确认之后才写进知识点。
 */
public class TemplateAdoption {

    /**
     * 一道官方题的判断结果。
     *
     * @param template 官方题的 slug
     * @param version  判断时官方题的版本；确认时版本变了，说明用户看到的已经不是现在的内容
     * @param kpId     用户的题里和它最接近的一道；没有接近的为 null
     * @param missing  官方题的要点里，最接近的那道没点到的几条原文
     * @param same     默认算不算同一道：算的关联上，不算的加入
     * @param decision 用户确认后才有
     */
    public record Item(String template, int version, Long kpId, List<String> missing, boolean same,
                       AdoptionDecision decision) {

        public Item decided(AdoptionDecision newDecision) {
            return new Item(template, version, kpId, missing, same, newDecision);
        }
    }

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** 加入哪个技能的核心题；为空是整份必会清单 */
    private String skillSlug;
    private AdoptionStatus status;
    /** 判断结果，{@link Item} 列表的 JSON；判断完才有 */
    private String items;
    /** 失败原因，直接显示给用户 */
    private String error;
    /** 没有调用模型时为空 */
    private String model;
    private String promptVersion;
    private Integer promptTokens;
    private Integer completionTokens;
    private Instant createdAt;
    private Instant finishedAt;
    private Instant confirmedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getSkillSlug() {
        return skillSlug;
    }

    public void setSkillSlug(String skillSlug) {
        this.skillSlug = skillSlug;
    }

    public AdoptionStatus getStatus() {
        return status;
    }

    public void setStatus(AdoptionStatus status) {
        this.status = status;
    }

    public String getItems() {
        return items;
    }

    public void setItems(String items) {
        this.items = items;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public void setPromptVersion(String promptVersion) {
        this.promptVersion = promptVersion;
    }

    public Integer getPromptTokens() {
        return promptTokens;
    }

    public void setPromptTokens(Integer promptTokens) {
        this.promptTokens = promptTokens;
    }

    public Integer getCompletionTokens() {
        return completionTokens;
    }

    public void setCompletionTokens(Integer completionTokens) {
        this.completionTokens = completionTokens;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public void setConfirmedAt(Instant confirmedAt) {
        this.confirmedAt = confirmedAt;
    }
}
