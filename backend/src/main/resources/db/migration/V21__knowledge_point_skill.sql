-- #140：知识点的主技能（决策 049 第 5 节、决策 057）。技能是仓库里的官方内容，不建表，这里只记 slug。
-- 两列都为空表示还没分；skill_source 有值而 skill_slug 为空表示“其他”（没对上官方技能）。

ALTER TABLE knowledge_point
    ADD COLUMN skill_slug   VARCHAR(64) NULL COMMENT '主技能：官方技能的 slug，或 project（项目经历）；为空是“其他”或还没分，看 skill_source',
    ADD COLUMN skill_source VARCHAR(16) NULL COMMENT '谁分的：AI（模型）/ USER（用户改的）/ RULE（按规则归到项目经历）/ TEMPLATE（官方题，第 4 步）；为空是还没分';
