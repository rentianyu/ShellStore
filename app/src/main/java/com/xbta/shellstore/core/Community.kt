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
     * 没装 QQ 时 startActivity 会抛 ActivityNotFoundException，由调用方回退到 [QQ_GROUP_URL]。
     */
    val qqGroupUri: String
        get() = "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=$QQ_GROUP&card_type=group&source=qrcode"

    /**
     * 兜底：QQ 官方加群网页（带群邀请 authKey，没装 QQ 时用浏览器打开也能进）。
     *
     * 必须用 https —— targetSdk 28+ 默认禁止明文 http，用 http 会被系统直接拦掉。
     */
    const val QQ_GROUP_URL =
        "https://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=RBNoqnxUlyyMmGvjFx0SFF8ndvhujuhu" +
            "&authKey=%2Br2VW6GzAJ33rCbIFEFefqlDLDk8PFDaUCqQq5BotITHo8mQDliRt5VI8a%2BbbFga" +
            "&noverify=0&group_code=773276432"

    /** 一句话简介，关于页的「项目简介」用 */
    const val INTRO =
        "Shell 商店（ShellStore）是一个本地优先的 Android 快捷命令库：把 shell 命令、url scheme、Intent " +
            "收进一份可搜索的清单，点一下就跑，也能固定到桌面、控制中心磁贴，或导出成独立小 App。"
}
