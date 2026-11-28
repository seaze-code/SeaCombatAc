<div align="center">

# SeaCombatAC

**Pure PvP & ML Combat Anti-Cheat for Spigot / Paper (`1.13 – 1.21.x`)**

[![Java](https://img.shields.io/badge/Java-8%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Paper](https://img.shields.io/badge/Spigot%20%2F%20Paper-1.13%20--%201.21.x-2B90D9?style=for-the-badge)](https://papermc.io/)
[![ProtocolLib](https://img.shields.io/badge/Dependency-ProtocolLib-5865F2?style=for-the-badge)](https://github.com/dmulloy2/ProtocolLib)
[![License](https://img.shields.io/badge/License-Unlicense-2EA44F?style=for-the-badge)](LICENSE)

*Built on [`kireikosasha/MX-Project`](https://github.com/kireikosasha/MX-Project) · Maintained & extended by **sea** as a personal PvP engineering project.*

</div>

---

> [!WARNING]
> **Personal Project & Testing Notice**
> This is a **personal project** built for learning, experimentation, and PvP anti-cheat research.
> **It has not yet been live-tested on a production Minecraft server.** Please test in a staging environment before using it on a live server, and tune `checks.yml` / `config.yml` as needed.

---

## Philosophy

Most all-in-one anti-cheats spend heavy CPU and generate false positives on movement edge cases (stairs, slabs, elytra, knockback, lagbacks). **SeaCombatAC** strips out all movement/world checks and focuses **100% on combat integrity** with:

- **Zero Netty-thread Bukkit API hazards** — entity bounding boxes and player block/attribute states are sampled safely on the main thread at 20 TPS into lock-free ring buffers.
- **Minimal packet overhead** — intercepts only the exact client combat packets needed (`ARM_ANIMATION`, `BLOCK_DIG`, `USE_ENTITY`), cutting ProtocolLib overhead by >85% compared to omni-packet listeners.
- **Vanilla-first accuracy** — every check is designed around real Minecraft protocol behavior for both `1.8` and `1.9–1.21.x` PvP.

---

## Combat Detection Suite

| Module | What It Detects | Vanilla-Safe Engineering |
| :--- | :--- | :--- |
| **`ReachCheck`** | Reach & Hitbox Expansion | Main-thread 20 TPS `EntityCache` BoundingBox ring buffer; evaluates both `from` & `to` eye positions across `transactionPing + 150ms`; respects `1.20.5+` `ENTITY_INTERACTION_RANGE`. |
| **`KillAuraPacketCheck`** | MultiAura, NoSwing, Out-of-FOV Angle | **MultiAura** compares exact client ticks (immune to lag bursts); **NoSwing** is order-independent (works for both 1.8 and 1.9+); **Angle** computes lag-compensated 3D AABB ray angles. |
| **`CriticalsCheck`** | GroundSpoof & PacketMicroHop | Main-thread block/state exemptions (stairs, slabs, carpets, liquids, climbables, ceilings, flying, vehicles) eliminate terrain false positives. |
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
Grab the latest compiled JAR from the [**Releases**](../../releases) page (or build from source below).

### 2. Install
1. Install [**ProtocolLib**](https://github.com/dmulloy2/ProtocolLib/releases) in your server's `plugins/` folder.
2. Drop `SeaCombatAC-1.0.0.jar` into `plugins/`.
3. Restart the server and customize `plugins/SeaCombatAC/config.yml` and `checks.yml`.

### 3. Build from Source
```bash
git clone https://github.com/seaze-code/SeaCombatAC.git
cd SeaCombatAC
mvn clean package
```
Output JAR: `target/SeaCombatAC-1.0.0.jar`

---

## Credits & License

- **Original Project & ML Engine**: [`pawsashatoy` (Kireiko Oleksandr)](https://github.com/kireikosasha/MX-Project) — *MX-Project & Millennium 5*
- **SeaCombatAC Fork, Combat Rewrites & Optimization**: [`sea` (`seaze-code`)](https://github.com/seaze-code)
- **License**: Released into the public domain under the **Unlicense** — see [`LICENSE`](LICENSE) for details.
