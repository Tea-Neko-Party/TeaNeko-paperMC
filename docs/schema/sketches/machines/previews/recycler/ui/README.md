# 回收机界面图

[四页离线试排](overview.png) · [无字底图对照](backgrounds.png) · [满仓、余量与失效状态](states.png) · [尺寸、槽位与文件摘要](layout.json)

机身上的双滚轮、铜轨和青绿色漆面延伸到主窗口。预览页的天平将原料与确认键分开，放弃余点时改用红铜护角和斜纹。标题、实际物品、数量、按钮与提示均留给游戏绘制。

| 页面 | 游戏尺寸底图 | 放大预览 | 带物品试排 | 对应槽位 |
| --- | --- | --- | --- | --- |
| 回收机 | [176 × 71](skins/recycler.png) | [无字](empty/recycler.png) | [领取芽珀](preview/recycler.png) | 10 选料、13 进度、16 出口。领空且有余点时才在 22 显示处理入口 |
| 选择回收物 | [176 × 107](skins/recycler_select.png) | [无字](empty/recycler_select.png) | [背包选料](preview/recycler_select.png) | 0～35 对应背包，40 显示说明，44 返回 |
| 回收预览 | [176 × 71](skins/recycler_preview.png) | [无字](empty/recycler_preview.png) | [核对与确认](preview/recycler_preview.png) | 10 原料、13 本批结果、16 确认或容量不足、22 重选 |
| 放弃剩余进度 | [176 × 71](skins/recycler_discard.png) | [无字](empty/recycler_discard.png) | [二次确认](preview/recycler_discard.png) | 10 取消、13 损失提醒、16 确认放弃或已失效 |

## 素材边界

MC-1.9.0 本地候选使用 `skins/` 中四张 PNG。回收预览的原图 `recycler_preview.png` 在资源包内命名为 `recycler_confirm.png`，避开生成器为校样保留的 `preview`，图像字节不变。其余三张沿用原名。

左上角为原点，标题从 (8, 6) 开始，第一格物品从 (8, 18) 开始，横纵间距均为 18 像素。物品格各预留 16 × 16 像素纯色区。主面板下方为连续背板，处理入口隐藏时不会留下一个独立按钮框。

`preview/` 与 `empty/` 是六倍离线排版。示例使用项目图标和本机 26.3 的物品贴图，空箱图标采用工坊美术样例，标题、数量和光照效果以游戏内实际显示为准。预览图、图标和示例文字不随底图打包进游戏。

![回收机界面试排](overview.png)
