# Activity Inspector (Meteor addon, Minecraft 1.21.11)

Build: `./gradlew build` -> `build/libs/activity-inspector-0.1.0.jar`. Needs Fabric Loader, Fabric API and Meteor Client for 1.21.11.

Passive: reads chunk data and entity positions the server already sent; sends no packets.
Module: Activity Inspector (category "Activity Inspector"). HUD element: activity-inspector (HUD editor).

## Quick config
Module > General > preset:
- UndergroundBases: tunnels 4.0, base-blocks 1.5, deepslate-artifacts 0.5, player time on, threshold 10
- FarmsAndGrowth: kelp, amethyst, cocoa, crops, wart, berries, cane; threshold 12
- Everything: all detectors; threshold 15
After applying, tweak anything. Raise threshold if too noisy, lower if nothing shows.
