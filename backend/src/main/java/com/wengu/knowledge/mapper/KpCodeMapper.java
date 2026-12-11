package com.wengu.knowledge.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wengu.knowledge.entity.KpCode;
import org.apache.ibatis.annotations.Mapper;

import java.util.Set;
import java.util.stream.Collectors;

@Mapper
public interface KpCodeMapper extends BaseMapper<KpCode> {

    /** 这个用户带源码（有 kp_code）的知识点 id，决定个人经历题是否参与调度（决策 051） */
    default Set<Long> kpIdsWithCode(long userId) {
        return selectList(new LambdaQueryWrapper<KpCode>()
                        .select(KpCode::getKpId)
                        .eq(KpCode::getUserId, userId))
                .stream()
                .map(KpCode::getKpId)
                .collect(Collectors.toSet());
    }
}
