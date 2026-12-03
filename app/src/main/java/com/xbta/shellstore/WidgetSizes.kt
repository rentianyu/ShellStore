package com.xbta.shellstore

/**
 * 5×7 网格里每个尺寸各注册一个 AppWidgetProvider。
 *
 * Android 的一个 <receiver> 就是一个组件名，同一个类不能声明两次，
 * 所以这里只做空壳继承，全部逻辑仍在 [ShellWidgetBase] / [ShellWidgets]。
 * 桌面上已有的 2×2 / 2×1 / 4×2 / 4×4 沿用旧类名，不能改名或删除。
 */
class ShellWidget_1x1 : ShellWidgetBase()
class ShellWidget_1x2 : ShellWidgetBase()
class ShellWidget_1x3 : ShellWidgetBase()
class ShellWidget_1x4 : ShellWidgetBase()
class ShellWidget_1x5 : ShellWidgetBase()
class ShellWidget_1x6 : ShellWidgetBase()
class ShellWidget_1x7 : ShellWidgetBase()
class ShellWidget_2x3 : ShellWidgetBase()
class ShellWidget_2x4 : ShellWidgetBase()
class ShellWidget_2x5 : ShellWidgetBase()
class ShellWidget_2x6 : ShellWidgetBase()
class ShellWidget_2x7 : ShellWidgetBase()
class ShellWidget_3x1 : ShellWidgetBase()
class ShellWidget_3x2 : ShellWidgetBase()
class ShellWidget_3x3 : ShellWidgetBase()
class ShellWidget_3x4 : ShellWidgetBase()
class ShellWidget_3x5 : ShellWidgetBase()
class ShellWidget_3x6 : ShellWidgetBase()
class ShellWidget_3x7 : ShellWidgetBase()
class ShellWidget_4x1 : ShellWidgetBase()
class ShellWidget_4x3 : ShellWidgetBase()
class ShellWidget_4x5 : ShellWidgetBase()
class ShellWidget_4x6 : ShellWidgetBase()
class ShellWidget_4x7 : ShellWidgetBase()
class ShellWidget_5x1 : ShellWidgetBase()
class ShellWidget_5x2 : ShellWidgetBase()
class ShellWidget_5x3 : ShellWidgetBase()
class ShellWidget_5x4 : ShellWidgetBase()
class ShellWidget_5x5 : ShellWidgetBase()
class ShellWidget_5x6 : ShellWidgetBase()
class ShellWidget_5x7 : ShellWidgetBase()
