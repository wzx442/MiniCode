// 来源：公众号@小林coding
// 后端八股网站：xiaolincoding.com
// Agent网站：xiaolinnote.com
// 简历模版：jianli.xiaolinnote.com

package com.mewcode.sandbox;

/**
 * OS 级沙箱的统一接口。
 * 不同平台（macOS seatbelt / Linux bubblewrap）各自实现。
 */
public interface Sandbox {
    SandboxAvailability availability();
    SandboxProcess launch(SandboxLaunchRequest request) throws SandboxException;
}
