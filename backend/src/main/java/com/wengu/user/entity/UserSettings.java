package com.wengu.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;

/** 用户设置，对应 user_settings 表（V1）。注册时写入默认值。 */
public class UserSettings {

    @TableId(type = IdType.INPUT)
    private Long userId;
    /** 每天新学几个知识点 */
    private Integer dailyNewLimit;
    /** IANA 时区，如 Asia/Shanghai */
    private String timezone;
    /** 一天从几点开始算，0～23 */
    private Integer dayStartHour;
    /** 老师的称呼（V14，决策 042） */
    private String teacherName;
    /**
     * 不考虑的技能 slug，JSON 数组（V23，决策 059），为空表示没有。
     * 改设置时整行更新不带它，免得把同时标的“不考虑”写回旧值；只由 UserSettingsService 单独更新这一列。
     */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String ignoredSkills;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Integer getDailyNewLimit() {
        return dailyNewLimit;
    }

    public void setDailyNewLimit(Integer dailyNewLimit) {
        this.dailyNewLimit = dailyNewLimit;
    }

    public String getTimezone() {
        return timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public Integer getDayStartHour() {
        return dayStartHour;
    }

    public void setDayStartHour(Integer dayStartHour) {
        this.dayStartHour = dayStartHour;
    }

    public String getTeacherName() {
        return teacherName;
    }

    public void setTeacherName(String teacherName) {
        this.teacherName = teacherName;
    }

    public String getIgnoredSkills() {
        return ignoredSkills;
    }

    public void setIgnoredSkills(String ignoredSkills) {
        this.ignoredSkills = ignoredSkills;
    }
}
