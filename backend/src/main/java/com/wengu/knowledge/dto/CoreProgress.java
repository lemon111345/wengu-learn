package com.wengu.knowledge.dto;

/**
 * 一组官方核心题（主问、追问）学到哪了（#144，决策 061 第 7 节）。和只数用户自己的题的 {@link SkillProgress} 分开给：
 * 还没加入的官方题不在用户的题库里，混成一个数就和知识库对不上了。
 *
 * @param progress 各状态的数量：加入过的用那道题的状态，没加入的算没学
 * @param notAdded 几道还没加入，大于 0 时才有可加入的
 */
public record CoreProgress(SkillProgress progress, int notAdded) {
}
