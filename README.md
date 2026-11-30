<p align="center"><img src="icon_512.png" width="128" alt="Cheonsang icon"></p>

# Cheonsang

A Fabric mod for Minecraft 26.3 that replaces the overworld sky with the real celestial sphere for any date and any place on Earth.

## Features
- Positions of stars, Sun, Moon, planets and moons computed for the observer's date and location. Planets use a truncated VSOP87 theory (1,259 terms); the maximum difference from PyEphem for 1800–2050 is 2.4″ (Neptune) to 12.6″ (Mars).
- Stars: HYG to magnitude 9, Tycho-2 to 13, and with the optional extra pack 32,061,510 Gaia DR3 stars to magnitude 15.2
- Observing equipment: four craftable telescopes placed as blocks (80 mm and 127 mm refractors and a 200 mm Newtonian on German equatorial mounts, 305 mm Dobsonian) with 11 eyepieces (40–3 mm) and tracking, plus handheld 10× binoculars
- Real optics: limiting magnitude, diffraction, exit pupil, central obstruction and transmission losses, diffraction spikes on reflectors, optional image orientation (mirror-reversed or rotated), seeing that changes from night to night
- Galaxies, nebulae and globular clusters drawn as seen in an eyepiece, based on Digitized Sky Survey plates
- Sky brightness model: twilight, moonlight, airglow, light pollution, dark adaptation, extinction and refraction
- Moon with libration and crater relief from the NASA LRO LOLA elevation model; Jupiter's bands and Great Red Spot, Saturn's rings, moons of Jupiter and Saturn at their real size
- Solar and lunar eclipses for the observer's place (Earth's shadow drawn on the Moon), meteor showers with trains and fireballs, aurora, zodiacal light
- Western 88 constellations or the Korean Cheonsang Yeolcha Bunyajido (289 asterisms)
- `/cfind` to find any object, `/cwhen` for when and where objects and events are visible (including `/cwhen moon 50` for a given phase), `/cplace` for a personal observing location
- Settings screen with tabs (sky display, place & time with a city list, tonight, equipment); server operators can set the server sky from it
- Screen day and night follow the real Sun altitude; mob spawning and sleeping stay vanilla
- English and Korean in game

## Release notes
Each version's changes are in [Releases](../../releases).

## Download
See [Releases](../../releases).
- `cheonsang-2.1.0.jar`: the mod (required on client and server)
- `cheonsang-extra-1.0.2.jar`: optional pack with Gaia stars to magnitude 15.2, Milky Way 16K/32K and an 8K Moon map with elevation data (about 443 MB). Requires Cheonsang 2.0.2 or later.

## Requirements
Minecraft 26.3, Fabric Loader 0.20.1 or later, Fabric API, Fabric Language Kotlin, Java 25.
Cloth Config API (settings screen) is bundled inside the jar.
On servers, install the mod on both the server and the clients.

## Building
```
./gradlew build
```
The jar is written to `build/libs/`. The repository contains the mod source and bundled data; the optional extra pack is distributed only as a release file.

## Known limitations
- Not compatible with Iris shaders
- `/cwhen` visibility uses altitude, darkness and moonlight only (no light pollution or weather)
- Stars use J2000 positions with precession only (no nutation, aberration or proper motion); the difference from Stellarium is about 1′
- Meteors follow the computer clock, so multiplayer players see the same meteors only as closely as their clocks agree

## Development
Planning, data selection, design decisions and in-game verification by itsnotfineart. The source code was written in collaboration with a generative AI (Anthropic Claude).

## License
Source code: MIT (see `LICENSE`). Original textures and icons by itsnotfineart: CC BY-SA 4.0.
Data files keep the licenses of their sources (see `CREDITS.txt`). The bundled Cloth Config API is LGPL-3.0. The deep-sky sketch atlas is derived from the Digitized Sky Surveys and is CC BY-NC-SA 4.0 (non-commercial).
