// 来源：公众号@小林coding
// 后端八股网站：xiaolincoding.com
// Agent网站：xiaolinnote.com
// 简历模版：jianli.xiaolinnote.com

package com.mewcode.sandbox;

import com.mewcode.sandbox.windows.WindowsSandbox;

import java.util.Locale;

/**
 * 根据当前操作系统返回对应的沙箱实现。
 * macOS 使用 seatbelt（sandbox-exec），Linux 使用 bubblewrap（bwrap），
 * 其他平台返回 null。
 */
public class SandboxFactory {

    private SandboxFactory() {}

    /**
     * 创建当前平台对应的沙箱实例。
     * 不支持的平台返回 null，调用方需判空。
     */
    public static Sandbox create() {
        return createForOs(System.getProperty("os.name", ""));
    }

    static Sandbox createForOs(String osName) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return new SeatbeltSandbox();
        }
        if (os.contains("linux")) {
            return new BwrapSandbox();
        }
        if (os.contains("windows")) {
            return new WindowsSandbox();
        }
        return null;
    }
}
