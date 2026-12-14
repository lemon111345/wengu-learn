-- #144：加入官方题。官方题是仓库里的内容，不建表，知识点上只记 slug。设计见决策 049 第 8 节、决策 061。

ALTER TABLE knowledge_point
    ADD COLUMN template_slug    VARCHAR(128) NULL COMMENT '对应的官方题 slug；为空是没有对应的官方题',
    ADD COLUMN template_version INT          NULL COMMENT '关联或复制时官方题的版本，以后用来提示官方内容有更新';

CREATE TABLE template_adoption (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    user_id           BIGINT       NOT NULL,
    skill_slug        VARCHAR(64)  NULL COMMENT '加入哪个技能的核心题；为空是整份必会清单',
    status            VARCHAR(16)  NOT NULL COMMENT 'RUNNING（判断中）/ READY（等用户确认）/ FAILED / CONFIRMED',
    items             LONGTEXT     NULL COMMENT '判断结果 JSON：[{template, version, kpId, missing, same, decision}]，kpId 是最接近的知识点；decision 确认后才有',
    error             VARCHAR(255) NULL COMMENT '失败原因，直接显示给用户',
    model             VARCHAR(64)  NULL COMMENT '没有调用模型时为空（这个范围内一道自己的题都没有）',
    prompt_version    VARCHAR(16)  NULL,
    prompt_tokens     INT          NULL COMMENT '各次调用累加',
    completion_tokens INT          NULL COMMENT '各次调用累加',
    created_at        DATETIME(3)  NOT NULL,
    finished_at       DATETIME(3)  NULL COMMENT '判断完（不论成败）的时间',
    confirmed_at      DATETIME(3)  NULL,
    PRIMARY KEY (id),
    KEY idx_template_adoption_user (user_id, status)
) COMMENT '一次加入官方题：AI 判断哪些已经有了，用户确认后才写进知识点';
