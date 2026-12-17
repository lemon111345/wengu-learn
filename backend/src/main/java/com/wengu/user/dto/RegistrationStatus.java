package com.wengu.user.dto;

/**
 * 注册是否开放。注册页据此决定显示表单还是“暂未开放注册”，以及要不要显示邀请码一栏。
 *
 * @param open 由 WENGU_ALLOW_REGISTRATION 控制，默认开放（决策 017）
 * @param inviteRequired 注册要不要邀请码，由 WENGU_INVITE_CODE 控制，默认不要（#194）。只说要不要，不返回邀请码
 */
public record RegistrationStatus(boolean open, boolean inviteRequired) {
}
