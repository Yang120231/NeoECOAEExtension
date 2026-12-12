---
navigation:
  title: ECO 存储系统
  icon: neoecoae:storage_system_l9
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
---

# ECO 存储系统

<GameScene zoom="4" interactive={true}>
  <ImportStructure src="../scenes/store_min.nbt" />
  <IsometricCamera yaw="45" pitch="30" />
</GameScene>

ECO 存储系统为 ME 网络提供大容量存储。上方是最小结构，可以旋转查看各个部件的位置；需要更多容量时，再沿长度方向扩展驱动器和能量元件。

## 先把结构搭起来

<ItemGrid>
</ItemGrid>

主机决定整套结构的等级，<ItemLink id="neoecoae:eco_drive" /> 用于放置 ECO 存储矩阵。高密度能量元件（<ItemLink id="neoecoae:energy_cell_l4" />、<ItemLink id="neoecoae:energy_cell_l6" />、<ItemLink id="neoecoae:energy_cell_l9" />）提供能量存储，等级必须与主机匹配。

<ItemLink id="neoecoae:storage_interface" /> 负责接入 ME 网络，<ItemLink id="neoecoae:storage_vent" /> 用于热量管理，<ItemLink id="neoecoae:storage_casing" /> 补齐结构框架。

搭建时先让主机朝外，再按场景确定各部件位置：

1. 用结构外壳搭出主机周围的框架，留出右方和右后方。
2. 在主机左后方放置通讯接口。
3. 在主机右侧水平排列驱动器。
4. 每一纵列驱动器背面，上下各放一个能量元件，中间放散热器。
5. 用外壳补齐剩余结构。

扩建时继续添加驱动器和能量元件。使用主机 UI 内的搭建按钮设置长度和镜像，然后开始搭建以补齐缺失方块。

## 主机等级

| 等级 | 控制器 | 基础矩阵容量 | 每个能量元件容量 |
|------|--------|----------|----------|
| L4 | <ItemLink id="neoecoae:storage_system_l4" /> | 每单元16 MiB | 10,000,000 AE |
| L6 | <ItemLink id="neoecoae:storage_system_l6" /> | 每单元64 MiB | 100,000,000 AE |
| L9 | <ItemLink id="neoecoae:storage_system_l9" /> | 每单元256 MiB | 1,000,000,000 AE |

三个等级分别对应入门的 L4、中级的 L6 和顶级的 L9，稀有度依次为罕见、稀有、史诗。准备材料时，把主机、能量元件和要使用的存储矩阵一起考虑。

## 装入存储矩阵

物品和流体矩阵都放入驱动器。两类矩阵各有 16 MiB、64 MiB、256 MiB 三档：

<ItemGrid>
</ItemGrid>

| 容量 | 物品矩阵 | 流体矩阵 |
|------|----------|----------|
| 16 MiB | <ItemLink id="neoecoae:eco_item_storage_cell_16m" /> | <ItemLink id="neoecoae:eco_fluid_storage_cell_16m" /> |
| 64 MiB | <ItemLink id="neoecoae:eco_item_storage_cell_64m" /> | <ItemLink id="neoecoae:eco_fluid_storage_cell_64m" /> |
| 256 MiB | <ItemLink id="neoecoae:eco_item_storage_cell_256m" /> | <ItemLink id="neoecoae:eco_fluid_storage_cell_256m" /> |


## 接入 ME 网络

结构形成后，通过通讯接口连接 ME 网络，就能从网络中的终端访问已存入的物品和流体。主机界面会显示当前能量存储水平和能量容量百分比。

<SubPages icons={true} />


通讯 IO 端口默认使用存储模式，向 ME 网络开放本机矩阵。输入模式将网络库存转入本机，输出模式将本机库存转入其他网络存储。27 格过滤列表为空时允许全部，设置后仅转移完整资源键匹配的资源；手持样本左键设置、右键清空，样本不消耗。液体容器默认选择流体，按住 Shift 选择容器物品。

“忽略创造盘吸入”默认开启，仅影响输入；“排除存储总线容器”默认开启，对输入和输出均生效。接收侧需有足够的兼容存储容量。容量使用率与资源分布分别表示空间占用和库存组成，悬停可查看完整数量。

## 恢复无限存储域

管理员可在游戏内执行 `/neoecoae storage_recover <uuid>`，然后用主手右键一台已成型且处于无限模式的存储主机。换用新主机时，其当前无限存储域必须为空。恢复主机当前的 UUID 可重新登记仍在主机内的成员矩阵。原存储域必须存在于当前存档中，且没有被其他已加载的主机使用。请先完成迁移或回填并解决数据故障。恢复操作会将主机重新挂接到已有库存。
