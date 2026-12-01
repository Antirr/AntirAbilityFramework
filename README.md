# Antir Ability Framework (Hytale · Java · ECS)

A data-driven ability framework for Hytale servers. Abilities are written in JSON and compiled once at load, so new abilities and changes need no code and no recompiling. Supporting systems (titles, traits, archetypes, skill trees, ability radials) reuse the same definitions instead of duplicating them. **Still in active development.**

## Key decisions
- **Built on Hytale's own interactions.** Casting, equipping, learning and cycling abilities are registered as native Interaction types (`CastAbility`, `EquipAbility`, `LearnAbility`, ...). Items and inputs use the game's existing interaction setup instead of a separate input layer, and an item can carry its own ability.
- **Ints and arrays at runtime.** Ability ids are interned once into int indices (`AbilityKey`), so runtime tables are plain arrays indexed by int instead of string-keyed maps. Components store their rows as primitive columns (`int[]`, `float[]`, `long[]`), which avoids boxing and per-row objects.
- **ECS for performance.** State lives in components on Hytale's entity store and is processed by systems. A component only exists while it has data (nothing on cooldown means no cooldown component), so systems only touch entities that need them.
- **Dynamic, not hard-coded.** An ability is a list of JSON instructions (`{ "Verb": ... }`) looked up in a registry and compiled into a program at load. A broken ability becomes a diagnostic that drops only that ability, and values can be overridden or modded at runtime without touching the definitions.

## Example
```json
{ "Type": "CastAbility", "Bar": "Technique", "Slot": 2, "Input": "Secondary" }
```
An item interaction that casts the secondary move of the ability in slot 2 of the Technique bar.

## Layout
`src/main/java/me/antir/abilityframework/builtin/` holds the modules. `ability`, `ability3` and `ability7` are successive iterations of the ability runtime.

Source only. It needs a Hytale server and its modding API to build.

## AI use
The architecture, requirements and design decisions are mine. Much of the implementation was written with AI assistance (Claude) under my direction.
