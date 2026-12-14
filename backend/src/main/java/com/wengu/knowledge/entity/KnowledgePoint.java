package com.wengu.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.wengu.knowledge.dto.KnowledgePointType;

import java.time.Instant;

/** 知识点，对应 knowledge_point 表（V1）。确认草稿时写入（#17），在知识库中编辑、删除、合并（#25）。 */
public class KnowledgePoint {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private KnowledgePointType type;
    /** 写成一个问题 */
    private String title;
    private String summary;
    private KnowledgePointStatus status;
    /** 新知识按 sort_order、id 派发 */
    private Integer sortOrder;
    /** 来自哪个草稿条目（#9 对比用，“恢复 AI 版本”的原文也从它取）；手动新建的知识点为空。合并保留主知识点自己的 */
    private Long draftItemId;
    /** 软删除的时间，为空表示没删（V11，决策 029） */
    private Instant deletedAt;
    /** 被合并时指向主知识点，同时写 deletedAt */
    private Long mergedInto;
    /** 主技能：官方技能的 slug 或 project；为空是“其他”或还没分，看 skillSource（V21，决策 049） */
    private String skillSlug;
    /** 谁分的；为空是还没分 */
    private SkillSource skillSource;
    /** 主技能下的主题 slug；为空是“没分主题”或还没分，看 topicSource（V22，决策 056） */
    private String topicSlug;
    /** 谁分的主题；为空是还没分。项目经历、其他没有主题，也为空 */
    private TopicSource topicSource;
    /** 对应的官方题 slug；为空是没有（V24，决策 061） */
    private String templateSlug;
    /** 关联或复制时官方题的版本 */
    private Integer templateVersion;
    private Instant createdAt;
    private Instant updatedAt;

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

    public KnowledgePointType getType() {
        return type;
    }

    public void setType(KnowledgePointType type) {
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public KnowledgePointStatus getStatus() {
        return status;
    }

    public void setStatus(KnowledgePointStatus status) {
        this.status = status;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Long getDraftItemId() {
        return draftItemId;
    }

    public void setDraftItemId(Long draftItemId) {
        this.draftItemId = draftItemId;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }

    public Long getMergedInto() {
        return mergedInto;
    }

    public void setMergedInto(Long mergedInto) {
        this.mergedInto = mergedInto;
    }

    public String getSkillSlug() {
        return skillSlug;
    }

    public void setSkillSlug(String skillSlug) {
        this.skillSlug = skillSlug;
    }

    public SkillSource getSkillSource() {
        return skillSource;
    }

    public void setSkillSource(SkillSource skillSource) {
        this.skillSource = skillSource;
    }

    public String getTopicSlug() {
        return topicSlug;
    }

    public void setTopicSlug(String topicSlug) {
        this.topicSlug = topicSlug;
    }

    public TopicSource getTopicSource() {
        return topicSource;
    }

    public void setTopicSource(TopicSource topicSource) {
        this.topicSource = topicSource;
    }

    public String getTemplateSlug() {
        return templateSlug;
    }

    public void setTemplateSlug(String templateSlug) {
        this.templateSlug = templateSlug;
    }

    public Integer getTemplateVersion() {
        return templateVersion;
    }

    public void setTemplateVersion(Integer templateVersion) {
        this.templateVersion = templateVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
