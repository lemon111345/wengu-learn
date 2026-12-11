-- #141：不考虑的技能。设计见决策 059。

ALTER TABLE user_settings
    ADD COLUMN ignored_skills TEXT NULL COMMENT '不考虑的技能 slug，JSON 数组 ["docker"]；为空表示没有（决策 049 第 10 节）';
