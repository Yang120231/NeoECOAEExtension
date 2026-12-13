---
navigation:
  title: ECO 存储系统
  icon: neoecoae:storage_system_l9
  position: 20
  parent: neoecoae_intro/index.md
item_ids:
  - neoecoae:storage_system_l4
  - neoecoae:storage_system_l6
  - neoecoae:storage_system_l9
  - neoecoae:eco_drive
  - neoecoae:storage_interface
  - neoecoae:storage_casing
  - neoecoae:storage_vent
  - neoecoae:energy_cell_l4
  - neoecoae:energy_cell_l6
  - neoecoae:energy_cell_l9
  - neoecoae:eco_item_storage_cell_16m
  - neoecoae:eco_item_storage_cell_64m
  - neoecoae:eco_item_storage_cell_256m
  - neoecoae:eco_fluid_storage_cell_16m
  - neoecoae:eco_fluid_storage_cell_64m
  - neoecoae:eco_fluid_storage_cell_256m
  - neoecoae:eco_infinite_cell_component
---

# ECO 存储子系统

# 什么是 ECO 存储子系统

相当于多方块结构的<ItemLink id="ae2:drive" />，用于存储大量资源

它的**长度可变**，拥有 3 种等级，用户可以选择最适合自己的建造

# 选择存储子系统的等级

<Row>
  <BlockImage id="neoecoae:storage_system_l4" scale="2"></BlockImage>
  <BlockImage id="neoecoae:storage_system_l6" scale="2"></BlockImage>
  <BlockImage id="neoecoae:storage_system_l9" scale="2"></BlockImage>
</Row>

ECO 存储子系统 分为 L4、L6 和 L9 三个等级，由**存储子系统主机**的等级决定

高级别的主机可以搭配低级的能量元件，但低级别的主机**不可以**搭配高级的能量元件

# 建造 ECO 存储子系统

以 L9 级别为例，结构必需的方块如下：

<ItemGrid>
  <ItemIcon id="neoecoae:storage_system_l9" />
  <ItemIcon id="neoecoae:storage_interface" />
  <ItemIcon id="neoecoae:eco_drive" />
  <ItemIcon id="neoecoae:energy_cell_l9" />
  <ItemIcon id="neoecoae:storage_vent" />
  <ItemIcon id="neoecoae:storage_casing" />
</ItemGrid>

> 在 EMI 中查看结构预览和所需材料。

将方块按下图搭建，即可建成 ECO 存储子系统

<Row>
<GameScene zoom="2" interactive={true}>
  <ImportStructure src="../scenes/store_min.nbt" />
  <IsometricCamera yaw="45" pitch="30" />
  <BoxAnnotation min="0 0 3" max="2 3 4" color="#FFD700" thickness="0.04">
    扩建时复制这块结构即可
  </BoxAnnotation>
</GameScene>
<GameScene zoom="1.5" interactive={true}>
  <ImportStructure src="../scenes/store_max.nbt" />
  <IsometricCamera yaw="65" pitch="30" />
  <BoxAnnotation min="0 0 3" max="2 3 14" color="#FFD700" thickness="0.04">
  </BoxAnnotation>
</GameScene>
</Row>

可以使用**主机**里的[多方块搭建](multiblock_builder.md)功能，自动搭建结构，其甚至支持镜像建造

# 装入存储矩阵

存储子系统**无法使用**常规的存储元件，必须使用 **ECO 存储矩阵**

高级子系统可以使用低级的存储矩阵，但低级子系统**不可以**使用高级的存储矩阵

<ItemGrid>
  <ItemIcon id="neoecoae:eco_item_storage_cell_16m" />
  <ItemIcon id="neoecoae:eco_item_storage_cell_64m" />
  <ItemIcon id="neoecoae:eco_item_storage_cell_256m" />
  <ItemIcon id="neoecoae:eco_fluid_storage_cell_16m" />
  <ItemIcon id="neoecoae:eco_fluid_storage_cell_64m" />
  <ItemIcon id="neoecoae:eco_fluid_storage_cell_256m" />
</ItemGrid>

# 接入 ME 网络

<BlockImage id="neoecoae:storage_interface" scale="2"></BlockImage>

子系统通过<ItemLink id="neoecoae:storage_interface" />连接 ME 网络

通讯 IO 端口默认使用存储模式，向 ME 网络开放本机矩阵。输入模式将网络库存转入本机，输出模式将本机库存转入其他网络存储。27 格过滤列表为空时允许全部，设置后仅转移完整资源键匹配的资源；手持样本左键设置、右键清空，样本不消耗。液体容器默认选择流体，按住 Shift 选择容器物品。

“忽略创造盘吸入”默认开启，仅影响输入；“排除存储总线容器”默认开启，对输入和输出均生效。接收侧需有足够的兼容存储容量。容量使用率与资源分布分别表示空间占用和库存组成，悬停可查看完整数量。

# 无限存储模式

<ItemImage id="neoecoae:eco_infinite_cell_component" scale="2" />

在发展的后期阶段可以获得可无限存储的存储子系统：
1. 搭建 L9 存储子系统
2. 在主机放入 64 个 <ItemLink id="neoecoae:eco_infinite_cell_component" />
3. 放入 12 个 L9 级别的空置的常规**存储矩阵**

成型后，必须维持成形条件，否则退出无限存储模式

## 恢复无限存储域

管理员可在游戏内执行 `/neoecoae storage_recover <uuid>`，然后用主手右键一台已成型且处于无限模式的存储主机。换用新主机时，其当前无限存储域必须为空。恢复主机当前的 UUID 可重新登记仍在主机内的成员矩阵。原存储域必须存在于当前存档中，且没有被其他已加载的主机使用。请先完成迁移或回填并解决数据故障。恢复操作会将主机重新挂接到已有库存。
