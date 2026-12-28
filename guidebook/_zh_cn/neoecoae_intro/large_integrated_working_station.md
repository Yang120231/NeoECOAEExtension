---
navigation:
  title: 大型集成工作站
  icon: neoecoae:integrated_working_station
  position: 24
  parent: neoecoae_intro/index.md
item_ids:
  - neoecoae:large_integrated_working_station_casing
  - neoecoae:large_integrated_working_station_input_hatch
  - neoecoae:large_integrated_working_station_smart_cooling_module
  - neoecoae:large_integrated_working_station_output_hatch
  - neoecoae:large_integrated_working_station_interface
  - neoecoae:integrated_working_station_module_empty
---

# 大型集成工作站

# 什么是大型集成工作站

- 一个多方块结构的加工机器
- **效率极高**，能一次并行加工数万份配方
- 支持 ECO 与 GTO 制作路线，无需安装附属升级卡。

# 搭建结构

结构必需的方块如下：

<ItemGrid>
<ItemIcon id="neoecoae:integrated_working_station" />
<ItemIcon id="neoecoae:large_integrated_working_station_casing" />
<ItemIcon id="neoecoae:large_integrated_working_station_interface" />
<ItemIcon id="neoecoae:large_integrated_working_station_input_hatch" />
<ItemIcon id="neoecoae:large_integrated_working_station_output_hatch" />
</ItemGrid>

> 在 EMI 中查看结构预览和所需材料。

将方块按下图搭建，即可建成大型集成工作站

<Row>
<GameScene interactive={true} zoom="3">
  <Block id="neoecoae:large_integrated_working_station_casing" x="0" y="0" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" x="1" y="0" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" x="2" y="0" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_output_hatch" x="0" y="0" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_interface" x="1" y="0" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_input_hatch" x="2" y="0" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" x="0" y="1" z="0"></Block>
  <Block id="neoecoae:integrated_working_station" x="1" y="1" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" x="2" y="1" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" x="0" y="1" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" x="1" y="1" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" x="2" y="1" z="1"></Block>
</GameScene>
<GameScene interactive={true} zoom="3">
  <ImportStructure src="../scenes/big_worker.nbt" />
  <IsometricCamera yaw="135" pitch="30" />
</GameScene>
</Row>

# 接入 ME 网络

<GameScene interactive={true} zoom="3">
  <ImportStructure src="../scenes/big_worker.nbt" />
  <IsometricCamera yaw="135" pitch="30" />
  <BoxAnnotation min="0 1 3" max="2 2 2" color="#FFA7FF" thickness="0.06" />
  <BoxAnnotation min="0 1 1" max="2 2 0" color="#FFA7FF" thickness="0.06" />
  <BoxAnnotation min="1 0 2" max="2 1 1" color="#FFA7FF" thickness="0.06" />
</GameScene>

> 框线标注的位置均可连接 AE2 网络或输入 FE

# 存放处理样板

<BlockImage id="neoecoae:large_integrated_working_station_interface" scale="2"></BlockImage>

<ItemLink id="neoecoae:large_integrated_working_station_interface" />内存放样板，装入<ItemLink id="ae2:capacity_card" />后可存放更多

本工程与 GTO 工作站配方在 EMI 的“大型集成工作站”分类中查看。十二种物品输入的配方仅在多方块工作站中加工，单方块工作站保留九输入配方类型。

# 提升工作效率

机器默认单批并行 256 份，加速后最高可达 262,144 份，加速必须借助**温度机制**

## 温度机制

![温度](../screenshots/computation/temperature.png)

开启**超频**并让机器持续运行，会升高机器的温度，进而提高挡位，加速运行，提高耗电

机器停止工作后，温度**自然冷却**

| 档位   |   需要的温度 |  单批并行上限 |
|------|--------:|--------:|
| 常规   |     无要求 |     256 |
| 4 温区 | ≥ 20 °C |  16,384 |
| 6 温区 | ≥ 50 °C |  65,536 |
| 9 温区 | ≥ 80 °C | 262,144 |

## 预热系统

![预热](../screenshots/computation/preheat.png)

不想靠加工慢慢升温，可以右键超频按钮开关**预热系统**，持续消耗电能，维持机器处于高温区

## 冷却系统

默认 MEDIUM 难度下，温度达到 125 °C 时过热停机；EASY 的停机温度为 100 °C。长时间满负载运行时需要主动冷却。

- 在主机界面打开**主动冷却**后，机器会持续消耗冷却液以降温，直至最低温度
- 缺少冷却液或输出仓已满时，主动冷却不生效
- 使用有副产物的冷却液时，需及时导出输出仓的废液

| 冷却液  |   每秒降温 | 副产物                   |
|------|-------:|-----------------------|
| 水 | 0.1 °C | 无 |
| 自定义 6 档冷却液 | 0.3 °C | 按配方 |
| 凛冰溶液 | 0.6 °C | 无                     |

冷却液越强，降温越快，但也可能把温度压制过低，降低运行速度

## 智能冷却控制器

<ItemLink id="neoecoae:large_integrated_working_station_smart_cooling_module" />可以自动调整机器的温度，使机器恒定工作在某一温区

<Row>
<GameScene interactive={true} zoom="3">
  <Block id="neoecoae:large_integrated_working_station_casing" p:formed="true" p:invisible="true" x="0" y="0" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" p:formed="true" p:invisible="true" x="1" y="0" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" p:formed="true" p:invisible="true" x="2" y="0" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" p:formed="true" p:invisible="true" x="0" y="1" z="0"></Block>
  <Block id="neoecoae:integrated_working_station" p:formed="true" p:smart_cooling="true" x="1" y="1" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" p:formed="true" p:invisible="true" x="2" y="1" z="0"></Block>
  <Block id="neoecoae:large_integrated_working_station_output_hatch" p:formed="true" x="0" y="0" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_interface" p:formed="true" x="1" y="0" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_input_hatch" p:formed="true" x="2" y="0" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" p:formed="true" p:invisible="true" x="0" y="1" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_smart_cooling_module" p:formed="true" p:facing="south" x="1" y="1" z="1"></Block>
  <Block id="neoecoae:large_integrated_working_station_casing" p:formed="true" p:invisible="true" x="2" y="1" z="1"></Block>
  <IsometricCamera yaw="45" pitch="30" />
  <BlockAnnotation x="1" y="1" z="1" color="#66bb6a" />
</GameScene>
![冷却控制器](../screenshots/computation/cool_control.png)
</Row>

- **恒温控制**：温度过低时，开始消耗**电量**自动加热；温度过高时，消耗**冷却液**自动冷却
- **自动调用 ME 网络中的冷却液**：从 EMI 拖入流体，在**冷却液缓存**区的标记槽指定冷却液

> 面板不带玩家背包；可先在主手持有流体容器，再打开模块并右键标记槽

---

# 常见问题

| 现象             | 原因与处理                                                      |
|----------------|------------------------------------------------------------|
| 放好方块但没有成型      | 检查结构是否正确，或改用自动搭建                                           |
| 开了超频仍只有 256 并行 | 温度还没到 20 °C；让机器持续运行，或右键超频按钮预热                              |
| 降温后任务只用 256 并行 | 开启超频使温度升回原档位门槛后自动恢复                                        |
| 开着冷却温度仍在上升     | 产热大于冷却；换更强的冷却液，或检查液量与输出仓                                   |
| 换了凛冰后温度一直降、掉档  | 冷却超过产热；改用较弱的冷却液，或使用智能冷却控制器                                 |
| 过热恢复进度不增长或归零   | 确认输入的是恢复用冷却液（默认为凛冰溶液），主动冷却开启，输出仓畅通，期间不要中断或重载                          |

> 一切温度问题都可以通过安装<ItemLink id="neoecoae:large_integrated_working_station_smart_cooling_module" />解决

---

## 温度难度：MEDIUM、EASY 与 NONE

> 这些东西比较深邃

服务器配置 `largeWorkstationThermalDifficulty` 决定温度机制的难度，可选 `NONE` / `EASY` / `MEDIUM`，默认 **MEDIUM**，修改后重新进入世界或重启服务器。`NONE` 关闭整个温度机制，见下一节。上文和下文的升温、冷却、过热与智能冷却数值均为 **EASY** 规则；MEDIUM 在此基础上有以下差别：

|      | EASY                                | MEDIUM（默认）                                                                      |
|------|-------------------------------------|---------------------------------------------------------------------------------|
| 过热停机 | 373.15 K（100 °C）                    | **398.15 K（125 °C）**                                                            |
| 主动冷却 | 固定速率：水 / 自定义 6 档冷却液 / 凛冰每秒 0.1 / 0.3 / 0.6 K | 随温度变化：每秒降温 = 固定速率 × (温度 − 273.15) / 85，在 358.15 K 时与 EASY 相同，越热降得越快             |
| 过热惩罚 | 无                                   | 超过 **358.15 K（85 °C）** 进入过热区                                                    |
| 智能冷却 | 固定 100000 AE/t，至少 300 mB/t          | 按实际带走的热量计费，见下文                                                                  |
| 加工产热 | 有加工就按满负载产热，与份数无关                    | **按份数线性计算**：负载 = 本 tick 加工份数 ÷ 291,271，最多 100%；9 档塞满 262,144 份时为 90%，256 份几乎不发热 |

**过热区。** 温度从 358.15 K 升向 398.15 K 时，三项惩罚逐步加重：

- **耗电**：配方的 AE 与 FE 消耗乘以 `e^(7413 × (1/358.15 − 1/温度))`。100 °C 时约 ×2.3，109 °C 时约 ×3.7，125 °C 时为 ×8。FE 部分按原账本算出后乘以倍率并向上取整。
- **速度**：线性降低，到停机线时只剩 40%；被跳过的 tick 既不推进也不产生加工热。
- **并行上限**：按耗电倍率的 −2/3 次方降低（`并行 = 耗电倍率^(−2/3)`），每 5% 一档；刚过 85 °C 时掉得最快，越往后越平，停机线时为 25%，即 9 档 262,144 降到 65,536，运行中实际最低 30%。只影响新接的单和补批，正在加工的批次不会缩小。

过热区内的加工产热还带有随温度起伏的波动，它只影响温度变化，不影响耗电。配合越热降得越快的冷却，手动控温时温度会停在不同的平衡点上，同样的负载与冷却液，从不同温度出发可能稳定在完全不同的位置，偶尔越过某个温度后会被推向更高的平衡点甚至停机。主机温度卡片会显示当前的耗电倍率、速度与并行比例。

**MEDIUM 的智能冷却。** 恒温或加热时不消耗冷却液；需要降温时，冷却液用量为 `300 × 需要带走的热量 ÷ 当前温度下每 100 mB 的冷却量`，目标越接近 273.15 K、负载越高，用量越大；运行电费为 `100000 AE × (冷却液用量 ÷ 300)²`。模块加热按手动预热的价格计费。目标设在过热区内时，配方照样按过热区规则受罚。

## 关闭温度机制：冷却液模式

将 `largeWorkstationThermalDifficulty` 设为 `NONE` 并重新进入世界或重启服务器后，工作站改用**冷却液模式**：不需要升温，也不会过热，并行上限直接由冷却液等级决定。

| 冷却液                |  单批并行上限 |
|--------------------|--------:|
| 无冷却液，或未同时开启超频与主动冷却 |     256 |
| 水                  |  16,384 |
| 自定义 6 档冷却液                  |  65,536 |
| 凛冰溶液               | 262,144 |

需要**超频**与**主动冷却**同时开启。超频批次每实际推进一个加工 tick 消耗 100 mB 冷却液（智能冷却控制器为 300 mB），空闲、缺电和暂停时不消耗。冷却液不足、等级低于批次要求或副产物堵塞时暂停，材料和进度保留。高等级冷却液可以维持低档位的批次。

切换模式不会丢弃已有批次。关闭期间保存的温度与过热状态仍会保留，重新开启温度机制后恢复检查，已过热的机器仍需完成过热恢复。

## 加工时间与能源

- **加工时间。** 当前新接收批次统一按 **1 tick** 实际加工，并行数量决定同时处理的份数，每份配方总费用不变。EMI 仍显示来源配方换算后的时间作为参考，不代表当前工作站的实际耗时；来源时间的 200 tick 上限不再限制新批次的加工速度。翻倍样板同比增加材料与费用，新批次仍按 1 tick 加工。等待输出不再扣加工能量；缺能量或冷却条件时保留进度。更新前已经接收的旧任务保留原来的加工时间、费用与已付进度，不在任务中途重新定价。

## 在线调整温度难度

管理员可用 `/neoecoae workstation` 查看当前难度。执行 `/neoecoae workstation temperature easy` 会立即切换到 EASY 并写入服务端配置。也可将 `easy` 换成 `medium` 或 `none`。切换到 EASY 后，温度达到 100 °C 的工作站会进入过热保护。

## 整合包自定义冷却配方

大型工作站接受 `max_overclock` 大于 0 的冷却配方。默认冷却速率和冷却液模式的单批并行上限按等级线性插值，9 档以上沿用 9 档默认值。例如 4 档默认每秒降温 0.2 K，每批最多加工 40,960 份。

可在冷却配方里设置 `workstation_cooling_rate`（每秒降温 K 数）和 `workstation_parallelism`（冷却液模式的单批并行上限）。省略或填 0 时使用默认值。MEDIUM 会按当前温度调整降温速率。副产物仍按配方比例结算，输出仓满时暂停耗液。

过热后必须连续供应恢复用冷却液 15 秒。流体标签 `neoecoae:workstation_recovery_coolants` 默认包含凛冰溶液，加入的流体也需要有效的冷却配方。

## GTO 配方与能源

本专版使用本工程与 GTO 制作路线。大型工作站无需安装附属升级卡，最多支持 12 种物品输入。加工能耗按 GTO 配方时长与 1 EU = 8 AE 换算，已有任务保留材料、进度和支付记录。

智能冷却控制器的网络拉取部件使用 AE2 输入总线，其余材料与冷却液需求与工作站配方一致。
