package com.wengu.common.controller;

import com.wengu.common.result.Result;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 这个网站自己的信息，不需要登录就能读（#192） */
@RestController
public class SiteController {

    private final SiteInfo info;

    public SiteController(@Value("${wengu.site.icp-number}") String icpNumber) {
        this.info = new SiteInfo(icpNumber.isBlank() ? null : icpNumber.strip());
    }

    /**
     * @param icpNumber ICP 备案号，显示在没登录也能看到的页面底部；没有配置时为 null，不显示
     */
    public record SiteInfo(String icpNumber) {
    }

    @GetMapping("/api/site")
    public Result<SiteInfo> site() {
        return Result.ok(info);
    }
}
