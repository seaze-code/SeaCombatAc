<div align="center">

# SeaCombatAC

**Pure PvP & ML Combat Anti-Cheat for Paper & Folia (`1.21.11 – 26.3`)**

[![Java](https://img.shields.io/badge/Java-25%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11%20--%2026.3-2B90D9?style=for-the-badge)](https://papermc.io/)
[![Folia](https://img.shields.io/badge/Folia-100%25%20Native-10B981?style=for-the-badge)](https://papermc.io/software/folia)
[![ProtocolLib](https://img.shields.io/badge/Dependency-ProtocolLib-5865F2?style=for-the-badge)](https://github.com/dmulloy2/ProtocolLib)
[![License](https://img.shields.io/badge/License-Unlicense-2EA44F?style=for-the-badge)](LICENSE)

*Built on [`kireikosasha/MX-Project`](https://github.com/kireikosasha/MX-Project) · Maintained & extended by **sea** as a personal PvP engineering project.*

</div>

---

> [!WARNING]
> **Personal Project & Testing Notice**
> This is a **personal project** built for learning, experimentation, and PvP anti-cheat research.
> **It has not yet been live-tested on a production Minecraft server.** Please test in a staging environment before using it on a live server, and tune `checks.yml` / `config.yml` as needed.

> [!IMPORTANT]
> **Strict Runtime Requirements**
> - **Java**: **Java 25 or newer** (compiled with `--release 25`).
> - **Minecraft**: **1.21.11 – 26.3 ONLY** — servers below `1.21.11` or above `26.3` are automatically rejected at startup.
> - **Platform**: **Paper** & **Folia** (`folia-supported: true` with 100% native regionized schedulers — zero `Bukkit.getScheduler()` calls anywhere).

---

## Philosophy

Most all-in-one anti-cheats spend heavy CPU and generate false positives on movement edge cases (stairs, slabs, elytra, knockback, lagbacks) or break completely on Folia's multithreaded regions. **SeaCombatAC** strips out all movement/world checks and focuses **100% on combat integrity** with:

- **100% Native Folia Architecture** — zero `Bukkit.getScheduler()` or synchronous `entity.teleport()` calls. Every player and active combat mob is sampled on its **own owning region thread** via `EntityScheduler.runAtFixedRate`, with `RegionScheduler`, `GlobalRegionScheduler`, `AsyncScheduler`, and `teleportAsync`.
- **Minimal Packet Overhead** — intercepts only the exact client combat packets needed (`ARM_ANIMATION`, `BLOCK_DIG`, `USE_ENTITY`), cutting ProtocolLib overhead by >85% compared to omni-packet listeners.
- **Vanilla-First Accuracy** — every check is designed around real modern Minecraft protocol behavior (`1.21.11 – 26.3`) without bogus heuristics that false-flag legitimate PvP.

---

## Combat Detection Suite

| Module | What It Detects | Vanilla-Safe & Folia-Safe Engineering |
| :--- | :--- | :--- |
| **`ReachCheck`** | Reach & Hitbox Expansion | Per-entity `EntityScheduler` 20 TPS BoundingBox ring buffer (`EntityCache`); evaluates both `from` & `to` eye positions across `transactionPing + 150ms`; respects `ENTITY_INTERACTION_RANGE`. |
| **`KillAuraPacketCheck`** | MultiAura, NoSwing, Out-of-FOV Angle | **MultiAura** compares exact client ticks (immune to lag bursts); **NoSwing** is order-independent; **Angle** computes lag-compensated 3D AABB ray angles. |
| **`CriticalsCheck`** | GroundSpoof & PacketMicroHop | Region-thread block/state exemptions (stairs, slabs, carpets, liquids, climbables, ceilings, flying, vehicles) eliminate terrain false positives. |
| **`AimMLCheck`** | AimAssist / KillAura Rotations | **Millennium 5 ML Engine** — BiLSTM RNN (`m1-rnn.dat`) + 7-model legacy ensemble. |
| **`AimHeuristicCheck`** | Mechanical / Non-human Aim | `Basic`, `Constant`, `Factor`, `Inconsistent`, `Invalid`, `Pattern`, `Smooth` + `Analysis`, `Complex`, `Statistics`. |
| **`AutoClickerCheck`** | Macros & Auto-Clickers | Real-time CPS ceiling, interval consistency, Kurtosis, and Shannon Entropy analysis. |
| **`VelocityCheck`** | Anti-Knockback *(optional)* | Horizontal & vertical knockback verification (disabled by default in `checks.yml`). |

---

## Commands & Permissions

Primary command: `/seacombatac` · Aliases: `/scac`, `/seacombat`, `/combatac`

| Command | Description |
| :--- | :--- |
| `/seacombatac alerts` | Toggle live anti-cheat violation alerts |
| `/seacombatac info <player>` | Inspect player ping, VL, sensitivity, and profile stats |
| `/seacombatac evidence <player>` | View recorded combat evidence signals |
| `/seacombatac activity <player>` | View saved rotation activity history |
| `/seacombatac log <player>` | View violation logs for a player |
| `/seacombatac stats` | Display global ban/block statistics |
| `/seacombatac debug` | Toggle verbose packet/check debug output |
| `/seacombatac reload` | Reload `config.yml` and `checks.yml` |

| Permission | Purpose |
| :--- | :--- |
| `seacombatac.admin` | Access `/seacombatac` commands and receive alerts |
| `seacombatac.bypass` | Exempt a player from checks & punishments |

---

## Quick Start

### 1. Download
Grab the latest compiled JAR from the [**Releases**](../../releases) page.

### 2. Install
1. Run **Paper** or **Folia** (`1.21.11 – 26.3`) on **Java 25+**.
2. Install [**ProtocolLib**](https://github.com/dmulloy2/ProtocolLib/releases) in `plugins/`.
3. Drop `SeaCombatAC-1.1.0.jar` into `plugins/`.
4. Restart the server and customize `plugins/SeaCombatAC/config.yml` and `checks.yml`.

### 3. Build from Source (Java 25)
```bash
git clone https://github.com/seaze-code/SeaCombatAc.git
cd SeaCombatAc
mvn clean package
```
Output JAR: `target/SeaCombatAC-1.1.0.jar`

---

## Credits & License

- **Original Project & ML Engine**: [`pawsashatoy` (Kireiko Oleksandr)](https://github.com/kireikosasha/MX-Project) — *MX-Project & Millennium 5*
- **SeaCombatAC Fork, Folia Rewrite & Optimization**: [`sea` (`seaze-code`)](https://github.com/seaze-code)
- **License**: Released into the public domain under the **Unlicense** — see [`LICENSE`](LICENSE) for details.
