---
navigation:
  title: Large Integrated Working Station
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

# Large Integrated Working Station

# What Is the Large Integrated Working Station

- A multiblock processing machine
- **Extremely efficient**, processing tens of thousands of recipe operations in parallel at once
- Supports ECO and GTO recipes without addon upgrade cards.

# Building the Structure

The structure requires the following blocks:

<ItemGrid>
<ItemIcon id="neoecoae:integrated_working_station" />
<ItemIcon id="neoecoae:large_integrated_working_station_casing" />
<ItemIcon id="neoecoae:large_integrated_working_station_interface" />
<ItemIcon id="neoecoae:large_integrated_working_station_input_hatch" />
<ItemIcon id="neoecoae:large_integrated_working_station_output_hatch" />
</ItemGrid>

> Check the structure preview and required materials in EMI.

Build the blocks as shown below to complete the Large Integrated Working Station.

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

# Connecting to the ME Network

<GameScene interactive={true} zoom="3">
  <ImportStructure src="../scenes/big_worker.nbt" />
  <IsometricCamera yaw="135" pitch="30" />
  <BoxAnnotation min="0 1 3" max="2 2 2" color="#FFA7FF" thickness="0.06" />
  <BoxAnnotation min="0 1 1" max="2 2 0" color="#FFA7FF" thickness="0.06" />
  <BoxAnnotation min="1 0 2" max="2 1 1" color="#FFA7FF" thickness="0.06" />
</GameScene>

> Every outlined position can connect to the AE2 network or accept FE input.

# Storing Processing Patterns

<BlockImage id="neoecoae:large_integrated_working_station_interface" scale="2"></BlockImage>

The <ItemLink id="neoecoae:large_integrated_working_station_interface" /> holds patterns; installing <ItemLink id="ae2:capacity_card" /> increases the number it can store.

Native ECO and GTO workstation recipes appear in EMI under **Large Integrated Working Station**. The multiblock accepts up to twelve item inputs, while the single-block station accepts up to nine.

# Improving Efficiency

The machine runs 256 parallel operations per batch by default, reaching up to 262,144 once accelerated, and acceleration requires the **temperature mechanic**.

## Temperature Mechanic

![Temperature](../screenshots/computation/temperature.png)

Enabling **overclocking** and running the machine continuously raises its temperature, which in turn raises its tier, accelerating operation and increasing power use.

Once the machine stops working, its temperature **cools down naturally**.

| Tier   |   Required temperature |  Parallel limit per batch |
|------|--------:|--------:|
| Regular   |     None |     256 |
| 4 zones | ≥ 20 °C |  16,384 |
| 6 zones | ≥ 50 °C |  65,536 |
| 9 zones | ≥ 80 °C | 262,144 |

## Preheat System

![Preheat](../screenshots/computation/preheat.png)

Instead of waiting for processing to heat the machine up, right-click the overclock button to toggle the **preheat system**, which keeps the machine in a high temperature zone at a continuous power cost.

## Cooling System

Overheating stops the machine at 125 °C on MEDIUM (default) or 100 °C on EASY. Use active cooling for sustained full loads.

- With **active cooling** enabled on the controller screen, the machine continuously consumes coolant to cool down, all the way to the minimum temperature
- Active cooling does nothing when coolant is missing or the output hatch is full
- With coolants that produce byproducts, drain the waste fluid from the output hatch promptly

| Coolant  |   Cooling per second | Byproduct                   |
|------|-------:|-----------------------|
| Water | 0.1 °C | None |
| Custom tier 6 coolant | 0.3 °C | Recipe-dependent |
| Cryotheum Solution | 0.6 °C | None                     |

Stronger coolants cool faster, but can also push the temperature too low and slow the machine down.

## Smart Cooling Controller

The <ItemLink id="neoecoae:large_integrated_working_station_smart_cooling_module" /> can adjust the machine's temperature automatically, holding it steady in a chosen temperature zone.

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
![Cooling controller](../screenshots/computation/cool_control.png)
</Row>

- **Thermostatic control**: when the temperature is too low it spends **power** to heat automatically; when too high it spends **coolant** to cool automatically
- **Automatic coolant from the ME network**: drag a fluid in from EMI to specify the coolant in the marking slot of the **coolant buffer** area

> The panel does not show the player inventory; hold a fluid container in your main hand, then open the module and right-click the marking slot.

---

# Troubleshooting

| Symptom             | Cause and fix                                                      |
|----------------|------------------------------------------------------------|
| Blocks placed but not formed      | Check the structure is correct, or switch to the auto builder                                           |
| Overclocking on but still only 256 parallel | The temperature has not reached 20 °C yet; keep the machine running, or right-click the overclock button to preheat                              |
| Tasks only use 256 parallel after cooling down | Enable overclocking so the temperature climbs back over the original tier threshold and it recovers automatically                                        |
| Temperature still rising with cooling on     | Heat production exceeds cooling; use a stronger coolant, or check the fluid amount and output hatch                                   |
| Temperature keeps falling and losing tiers after switching to Cryotheum  | Cooling exceeds heat production; use a weaker coolant, or use the smart cooling controller                                 |
| Overheat recovery progress does not grow or resets to zero   | Confirm that Cryotheum Solution is being supplied, active cooling is on, the output hatch is clear, and nothing interrupts or reloads during recovery                          |

> Every temperature problem can be solved by installing the <ItemLink id="neoecoae:large_integrated_working_station_smart_cooling_module" />

---

## Thermal Difficulty: MEDIUM, EASY and NONE

> This part gets deep

The server config `largeWorkstationThermalDifficulty` sets the difficulty of the temperature mechanic, with `NONE` / `EASY` / `MEDIUM` available and **MEDIUM** as the default; re-enter the world or restart the server after changing it. `NONE` disables the whole temperature mechanic, see the next section. The heating, cooling, overheating and smart cooling values above and below are all **EASY** rules; MEDIUM differs from it as follows:

|      | EASY                                | MEDIUM (default)                                                                      |
|------|-------------------------------------|---------------------------------------------------------------------------------|
| Overheat shutdown | 373.15 K (100 °C)                    | **398.15 K (125 °C)**                                                            |
| Active cooling | Fixed rate: water / custom tier 6 coolant / cryotheum 0.1 / 0.3 / 0.6 K per second | Varies with temperature: cooling per second = fixed rate × (temperature − 273.15) / 85, the same as EASY at 358.15 K, and faster the hotter it gets             |
| Overheat penalty | None                                   | Above **358.15 K (85 °C)** it enters the overheat zone                                                    |
| Smart cooling | Fixed 100000 AE/t, at least 300 mB/t          | Billed by the heat actually removed, see below                                                                  |
| Processing heat | Any processing produces full-load heat, regardless of count                    | **Scales linearly with count**: load = crafts this tick ÷ 291,271, up to 100%; a full 9-tier batch of 262,144 heats at 90%, while 256 barely heats |

**The overheat zone.** As the temperature climbs from 358.15 K toward 398.15 K, three penalties grow steadily:

- **Power**: the recipe's AE and FE costs are multiplied by `e^(7413 × (1/358.15 − 1/temperature))`. At 100 °C about ×2.3, at 109 °C about ×3.7, and ×8 at 125 °C. The FE portion is calculated from the original ledger, then multiplied and rounded up.
- **Speed**: falls linearly, leaving only 40% at the shutdown line; skipped ticks neither advance nor produce processing heat.
- **Parallel limit**: falls by the −2/3 power of the power multiplier (`parallel = power multiplier^(−2/3)`), in 5% steps; it drops fastest just above 85 °C and flattens out later, reaching 25% at the shutdown line, i.e. 262,144 at 9 tiers falls to 65,536, with an actual in-operation floor of 30%. Only new orders and refills are affected; batches already being processed do not shrink.

Processing heat inside the overheat zone also fluctuates with temperature, which affects only the temperature change and never the power bill. Combined with cooling that gets faster the hotter it is, manual temperature control settles at different equilibrium points: with the same load and coolant, starting from different temperatures can settle in completely different places, and occasionally crossing a certain temperature pushes the machine to a higher equilibrium or even to a shutdown. The controller temperature card shows the current power multiplier, speed and parallel ratio.

**MEDIUM smart cooling.** Holding or heating consumes no coolant; when cooling is needed, the coolant used is `300 × heat to remove ÷ cooling per 100 mB at the current temperature`, and the closer the target is to 273.15 K and the higher the load, the more is used; the running power cost is `100000 AE × (coolant used ÷ 300)²`. Module heating is billed at the manual preheat price. When the target is set inside the overheat zone, recipes are still penalised by the overheat zone rules.

## Disabling the Temperature Mechanic: Coolant Mode

After setting `largeWorkstationThermalDifficulty` to `NONE` and re-entering the world or restarting the server, the workstation switches to **coolant mode**: no heating is needed and it cannot overheat, and the parallel limit is set directly by the coolant tier.

| Coolant                |  Parallel limit per batch |
|--------------------|--------:|
| No coolant, or overclocking and active cooling not both enabled |     256 |
| Water                  |  16,384 |
| Custom tier 6 coolant                  |  65,536 |
| Cryotheum Solution               | 262,144 |

**Overclocking** and **active cooling** must both be enabled. An overclocked batch consumes 100 mB of coolant for each processing tick it actually advances (300 mB for the smart cooling controller), and nothing is consumed while idle, unpowered or paused. It pauses when coolant runs short, the tier is below the batch requirement, or byproducts are blocked, keeping materials and progress. A higher-tier coolant can sustain lower-tier batches.

Switching modes does not discard existing batches. The temperature and overheat state saved while the mechanic was off are retained, and checks resume when it is turned back on; machines that are already overheated still need to complete overheat recovery.

## Processing time and energy

- **Processing time.** Newly accepted batches currently process in **one tick**. Parallelism determines simultaneous operations, and total per-craft costs stay unchanged. EMI retains the converted source-recipe duration as a reference rather than the workstation's actual runtime; the source duration's 200-tick cap does not limit new batches. Multiplied patterns scale materials and costs proportionally; new batches still process in one tick. Waiting for output space does not charge processing energy; energy or cooling shortages preserve progress. Previously accepted tasks retain their recorded duration, costs and paid progress without being repriced during processing.

## Changing the temperature difficulty

Administrators can check the current difficulty with `/neoecoae workstation`. Run `/neoecoae workstation temperature easy` to apply EASY immediately and save it in the server configuration. The other choices are `medium` and `none`. Switching to EASY triggers overheat protection at 100 °C or above.

## Custom cooling recipes in modpacks

The workstation accepts cooling recipes with a positive `max_overclock`. It interpolates the default cooling rate and coolant-mode batch limit between tiers. Tiers above 9 use tier 9 defaults. For example, tier 4 removes 0.2 K per second and supports 40,960 crafts per batch.

Set `workstation_cooling_rate` in kelvin per second and `workstation_parallelism` in crafts per batch in coolant mode. Omit either field or use zero to keep its default. MEDIUM scales the rate with the current temperature. Byproducts retain the recipe ratio. A full output tank pauses coolant consumption.

Overheat recovery requires 15 uninterrupted seconds of coolant from the `neoecoae:workstation_recovery_coolants` fluid tag. It contains Cryotheum Solution by default. Each added fluid also needs a valid cooling recipe.

## GTO recipes and energy

This edition uses native ECO and GTO progression. The large workstation needs no addon upgrade card and supports up to 12 item inputs. GTO processing energy follows the recipe duration at 1 EU = 8 AE. Existing tasks retain their materials, progress and payment records.

The smart controller uses the existing AE2 Import Bus as its network-pull component. Its remaining material and coolant requirements follow the workstation recipe.
