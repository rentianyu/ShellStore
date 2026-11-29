package com.xbta.shellstore.core

/**
 * 作者与社区信息 —— 「我的」页顶部与「关于」页共用，改一处两边同步。
 *
 * 纯常量，不 import 任何 android.*，可以直接在桌面跑。
 */
object Community {

    /** 作者署名 */
    const val AUTHOR = "小贝塔"

    /** 项目仓库地址 */
    const val REPO = "https://github.com/rentianyu/ShellStore"

    /** 展示用的短仓库名 */
    const val REPO_SHORT = "github.com/rentianyu/ShellStore"

    /** QQ 群号 */
    const val QQ_GROUP = "773276432"

    /**
     * 唤起 QQ 的群名片（装了 QQ 直接进群资料页，可点加入）。
     *
     * 没装 QQ 时 startActivity 会抛 ActivityNotFoundException，由调用方回退到「复制群号」。
     */
    val qqGroupUri: String
        get() = "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=$QQ_GROUP&card_type=group&source=qrcode"

    /** 一句话简介，关于页的「项目简介」用 */
    const val INTRO =
        "Shell 商店（ShellStore）是一个本地优先的 Android 快捷命令库：把 shell 命令、url scheme、Intent " +
            "收进一份可搜索的清单，点一下就跑，也能固定到桌面、控制中心磁贴，或导出成独立小 App。"
}
