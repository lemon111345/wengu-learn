package com.wengu.skill.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 技能图的主干（决策 060）：检查图谱文件里写的上级和列号，算出每个技能画在第几列、第几行。
 * <p>
 * 只有没有下级的技能写列号，上级自动放在下级的正中。这样加一个技能只要写它自己的列号，不用挪它上面的。
 */
final class SkillTree {

    record Position(double column, int row) {
    }

    private SkillTree() {
    }

    /**
     * @param refs     图谱里的技能，slug 不为空、不重复（其他检查已经记过了）
     * @param problems 有问题时往里加
     * @return 每个技能的位置；有问题时是空的
     */
    static Map<String, Position> layout(List<SkillCatalogLoader.SkillRef> refs, List<String> problems) {
        Map<String, SkillCatalogLoader.SkillRef> bySlug = new LinkedHashMap<>();
        refs.forEach(ref -> bySlug.put(ref.slug(), ref));
        int before = problems.size();

        checkParents(bySlug, problems);
        if (problems.size() > before) {
            return Map.of(); // 上级不对，下面没法算
        }
        Map<String, List<String>> children = new HashMap<>();
        for (SkillCatalogLoader.SkillRef ref : refs) {
            if (ref.parent() != null) {
                children.computeIfAbsent(ref.parent(), slug -> new ArrayList<>()).add(ref.slug());
            }
        }
        checkColumns(refs, children, problems);
        if (problems.size() > before) {
            return Map.of();
        }
        Map<String, Position> positions = new HashMap<>();
        for (String slug : bySlug.keySet()) {
            positions.put(slug, new Position(column(slug, bySlug, children), row(slug, bySlug)));
        }
        checkOverlap(bySlug.keySet(), positions, problems);
        return problems.size() > before ? Map.of() : positions;
    }

    /** 上级要在图谱里，而且顺着上级往上走不能绕回来 */
    private static void checkParents(Map<String, SkillCatalogLoader.SkillRef> bySlug, List<String> problems) {
        boolean missing = false;
        for (SkillCatalogLoader.SkillRef ref : bySlug.values()) {
            if (ref.parent() != null && !bySlug.containsKey(ref.parent())) {
                problems.add("技能 " + ref.slug() + " 的上级 " + ref.parent() + " 不在图谱里");
                missing = true;
            }
        }
        if (missing) {
            return;
        }
        for (String slug : bySlug.keySet()) {
            Set<String> seen = new HashSet<>();
            String current = slug;
            while (current != null && seen.add(current)) {
                current = bySlug.get(current).parent();
            }
            if (current != null) {
                problems.add("技能 " + slug + " 往上找上级时绕成了一圈");
            }
        }
    }

    private static void checkColumns(List<SkillCatalogLoader.SkillRef> refs, Map<String, List<String>> children,
                                     List<String> problems) {
        for (SkillCatalogLoader.SkillRef ref : refs) {
            boolean leaf = !children.containsKey(ref.slug());
            if (leaf && (ref.column() == null || ref.column() < 0)) {
                problems.add("技能 " + ref.slug() + " 没有下级，要写 column（从 0 开始）");
            } else if (!leaf && ref.column() != null) {
                // 写了也不会生效，不如直接报错
                problems.add("技能 " + ref.slug() + " 有下级，自动放在下级的正中，不要写 column");
            }
        }
    }

    private static void checkOverlap(Set<String> slugs, Map<String, Position> positions, List<String> problems) {
        Map<Position, String> taken = new HashMap<>();
        for (String slug : slugs) {
            String other = taken.putIfAbsent(positions.get(slug), slug);
            if (other != null) {
                problems.add("技能 " + other + " 和 " + slug + " 画在了同一个位置，改一下 column");
            }
        }
    }

    private static double column(String slug, Map<String, SkillCatalogLoader.SkillRef> bySlug,
                                 Map<String, List<String>> children) {
        List<String> below = children.get(slug);
        if (below == null) {
            return bySlug.get(slug).column();
        }
        double min = Double.MAX_VALUE;
        double max = 0;
        for (String child : below) {
            double column = column(child, bySlug, children);
            min = Math.min(min, column);
            max = Math.max(max, column);
        }
        return (min + max) / 2;
    }

    private static int row(String slug, Map<String, SkillCatalogLoader.SkillRef> bySlug) {
        int row = 0;
        for (String parent = bySlug.get(slug).parent(); parent != null; parent = bySlug.get(parent).parent()) {
            row++;
        }
        return row;
    }
}
