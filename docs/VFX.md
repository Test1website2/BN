# The 3D effect layer

All glowing models are vanilla `item_display` entities that the server spawns and animates (`Vfx.java`, `VfxKit.java`).
Each one shows one of our own item models (`assets/betenoire/items/vfx/*.json` -> `models/item/vfx/*.json` ->
`textures/item/vfx/*.png`), full-bright, smoothly interpolated, visible to every player that has the mod.
Nothing touches anyone's inventory and nothing is saved to the world (a cleanup hook removes strays).

## Where each effect lives
| Effect | File |
|--------|------|
| Fists glow, held needle, held scythe, scythe sweep, punch flares | `HeldVfx` |
| Thrown needle (weapon spear and soul spear) | `SpearProjectile` |
| Z windup: heart, threads, droplet, needle; soul heart on a thread | `Kleptophobia`, `SoulOrb` |
| C: slime arm, hand/foot auras, rune circle, afterimages, cracked ground | `Basophobia` |
| V: body wrap, rune circle on the target, dash line, needle, big Akumu, cutscene shots | `Aicophobia`, `Cinematic` |
| B: rune circle, great rings, crown, reflect beams, damage reflection | `Rhabdophobia`, `NegativeDome` |
| Akumu shield wall | `AkumuShield` (called from `AkumuBlock`) |
| Reusable presets (flash, flare, rings, crack, beams, afterimages) | `VfxKit` |

## Tuning
- Sizes, timings and colours are plain numbers at the top of each class (e.g. `Kleptophobia.STRAND_START`).
- To restyle a texture or model edit `tools/generate_vfx.py` and run `python3 tools/generate_vfx.py`
  (needs Pillow + numpy). `tools/vfx_preview.png` is a contact sheet of every texture.
- Conventions: sprites are 1x1 block planes; needle tips point to -Z; beams run along Z; the scythe origin is its grip.

## Cutscene camera
`Cinematic` tells the client where the camera should be each tick, `CameraMixin` moves the view there. The real player
is never moved. `/bete cinematic off` disables it. If packets stop for 5 ticks the camera is given back automatically.

## If nothing shows
Look in `latest.log` for `VFX command failed`: the log line contains the exact command and the reason.
