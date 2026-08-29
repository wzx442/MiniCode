// 来源：公众号@小林coding
// 后端八股网站：xiaolincoding.com
// Agent网站：xiaolinnote.com
// 简历模版：jianli.xiaolinnote.com

package com.mewcode.sandbox;

import java.util.List;
import java.util.Objects;

/**
 * 控制沙箱的读写和网络权限。
 */
public class SandboxConfig {

    private final List<String> allowWrite;   // 允许写入的路径列表
    private final List<String> denyWrite;    // 始终只读的路径（优先级高于 allowWrite）
    private final boolean networkEnabled;    // 是否允许网络访问

    public SandboxConfig(List<String> allowWrite, List<String> denyWrite, boolean networkEnabled) {
        this.allowWrite = immutablePaths(allowWrite, "allowWrite");
        this.denyWrite = immutablePaths(denyWrite, "denyWrite");
        this.networkEnabled = networkEnabled;
    }

    public List<String> getAllowWrite() { return allowWrite; }
    public List<String> getDenyWrite() { return denyWrite; }
    public boolean isNetworkEnabled() { return networkEnabled; }

    private static List<String> immutablePaths(List<String> paths, String name) {
        if (paths == null) return List.of();
        for (String path : paths) {
            if (path == null || path.isBlank()) throw new IllegalArgumentException(name + " contains a blank path");
        }
        return paths.stream().map(Objects::requireNonNull).toList();
    }
}
