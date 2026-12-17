package com.wengu.knowledge.dto;

import java.util.List;

/**
 * 处理有更新的官方题。没写进来的这次不处理，下次照样提示。
 */
public record ConfirmUpdatesRequest(List<Item> items) {

    /**
     * @param version 用户看到的官方题版本，用来发现页面打开之后官方又改了
     */
    public record Item(Long kpId, Integer version, UpdateDecision decision) {
    }
}
