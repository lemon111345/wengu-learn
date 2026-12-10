ALTER TABLE knowledge_point
    ADD COLUMN topic_slug   VARCHAR(64) NULL COMMENT '主技能下的主题 slug（决策 056）；为空是“没分主题”或还没分，看 topic_source',
    ADD COLUMN topic_source VARCHAR(16) NULL COMMENT '谁分的：AI（模型）/ USER（用户改的）/ TEMPLATE（官方题，第 4 步）；为空是还没分。项目经历、其他没有主题，两列都为空';
