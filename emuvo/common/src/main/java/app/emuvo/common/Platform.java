/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Systems Emuvo can run. JAVA is handled by the J2ME Loader part of the app. */
public enum Platform {
	JAVA("java", "Java", null, new String[]{"jar", "jad", "kjx"}, false),
	GBA("gba", "Game Boy Advance", "mgba", new String[]{"gba", "agb"}, true),
	PSX("psx", "PS1", "pcsx_rearmed", new String[]{"cue", "pbp", "chd", "m3u", "bin", "iso", "img"}, true),
	MEGADRIVE("md", "Sega Mega Drive", "clownmdemu", new String[]{"md", "gen", "smd", "bin"}, true),
	SNES("snes", "Super Nintendo", "bsnes", new String[]{"sfc", "smc"}, true),
	PSP("psp", "PSP", "ppsspp", new String[]{"iso", "cso", "pbp", "chd", "elf"}, true),
	N64("n64", "Nintendo 64", "mupen64plus_next_gles3", new String[]{"z64", "n64", "v64"}, true),
	NDS("nds", "Nintendo DS", "melondsds", new String[]{"nds", "dsi"}, false),
	/** (Dev 2026-12-20) Wii U on Cemu's Android port (module core_wiiu, Android 11+, Vulkan); the player's games (.wua / .wud / .wux / .rpx) and keys. */
	WIIU("wiiu", "Nintendo Wii U", "cemu", new String[]{"wua", "wud", "wux", "rpx"}, true),
	/** (Dev 2026-12-20) PlayStation 3 on ARMSX3 (RPCS3; module core_ps3, Android 13+, Vulkan); the player's disc images (.iso with a PS3VOLUME) and firmware (<system>/ps3/PS3UPDAT.PUP). */
	PS3("ps3", "Sony PlayStation 3", "armsx3", new String[]{"iso"}, true),
	/** (Dev 2026-12-20, mobile systems) N-Gage, N-Gage 2.0 and Symbian S60 phones on EKA2L1 (module core_symbian); the
	 * player's device firmware (ROM, RPKG) in <system>/symbian; games .sis / .sisx, N-Gage 2.0 .n-gage. */
	SYMBIAN("symbian", "Nokia N-Gage / Symbian", "eka2l1", new String[]{"sis", "sisx", "n-gage"}, false),
	/** (Dev 2026-12-20) PlayStation Vita on Vita3K's libretro core with Emuvo's Vulkan frontend (module core_vita, Android 9+, Vulkan 1.1); the player's firmware in <system>/vita3k. */
	VITA("vita", "Sony PlayStation Vita", "vita3k", new String[]{"vpk"}, true),
	/** (Dev, owner 2026-12-20 «3DS (Azahar) модулін бастау») Nintendo 3DS on Azahar's libretro core (module core_3ds, Android 9+); decrypted games only. */
	N3DS("3ds", "Nintendo 3DS", "azahar", new String[]{"3ds", "cci", "cxi", "3dsx", "z3dsx", "zcci", "zcxi"}, false),
	DREAMCAST("dc", "Sega Dreamcast", "flycast", new String[]{"gdi", "cdi", "chd", "cue", "m3u", "bin"}, true),
	/**
	 * Portable/arcade expansion (Dev, 2026-12-20): Sega NAOMI, NAOMI 2, Sammy Atomiswave and Sega System SP on the
	 * Dreamcast's Flycast engine (module core_dc). A game is the MAME-named romset .zip; it is one of these only when
	 * its name is in Flycast's own romset table (FlycastArcadeSets), else a .zip stays generic Arcade. Only Flycast's
	 * own list files (.lst) by extension: a .zip is never claimed by extension. The player's BIOS zip is required.
	 */
	NAOMI("naomi", "Sega NAOMI", "flycast", new String[]{"lst"}, true),
	NAOMI2("naomi2", "Sega NAOMI 2", "flycast", new String[]{"lst"}, true),
	ATOMISWAVE("aw", "Sammy Atomiswave", "flycast", new String[]{"lst"}, true),
	SYSTEMSP("syssp", "Sega System SP", "flycast", new String[]{"lst"}, true),
	/** (Dev; owner 2026-12-21 21:35 «Иә») Namco System 246 / 256 arcade boards on Play!'s libretro core (its arcade
	 * drivers, tools/cores/play/arcade.py): a .zip named like one of Play!'s arcadedefs, its disc / hard disk CHD beside it */
	NAMCO246("namco246", "Namco System 246 / 256", "play", new String[]{"zip"}, true),
	PS2("ps2", "PS2", "play", new String[]{"iso", "chd", "cso", "isz", "bin"}, true),
	GAMECUBE("gc", "Nintendo GameCube", "dolphin", new String[]{"iso", "gcm", "rvz", "gcz", "ciso", "dol"}, true),
	WII("wii", "Nintendo Wii", "dolphin", new String[]{"wbfs", "iso", "rvz", "gcz", "wad", "ciso"}, true),
	/**
	 * (Dev, owner 2026-12-20 «Xbox 360 толық қос») Xenia through Xeo's Android port (module core_x360, own
	 * process, Vulkan, Android 7.0+). A disc image (.iso: its XDVDFS volume is checked by RetroImporter) or a
	 * game's .xex.
	 */
	XBOX360("x360", "Microsoft Xbox 360", "xenia", new String[]{"iso", "xex"}, true),
	/** DOS and Windows 3.x / 9x PC games on DOSBox Pure (a game is usually a .zip of its folder). */
	DOS("dos", "DOS (PC)", "dosbox_pure", new String[]{"zip", "dosz", "exe", "com", "bat", "iso", "chd", "cue",
			"img", "ima", "vhd", "m3u"}, true),
	/**
	 * Package A (2026-12-06): NES / Famicom / Dendy on FCEUmm (one platform: the Dendy and the
	 * regions are FCEUmm's own region setting). .fds needs the player's disksys.rom (LaunchCheck).
	 */
	NES("nes", "Nintendo NES / Famicom", "fceumm", new String[]{"nes", "fds", "unf", "unif"}, true),
	/** Game Boy and Game Boy Color on the GBA's mGBA library (no second copy; own settings file, {@link #optionsCore()}). */
	GB("gb", "Game Boy", "mgba", new String[]{"gb"}, true),
	GBC("gbc", "Game Boy Color", "mgba", new String[]{"gbc"}, true),
	/** Master System / Mark III, Game Gear and SG-1000 on Gearsystem (one library, a settings file each). */
	SMS("sms", "Sega Master System", "gearsystem", new String[]{"sms", "bin"}, true),
	GG("gg", "Sega Game Gear", "gearsystem", new String[]{"gg", "bin"}, true),
	SG1000("sg", "Sega SG-1000", "gearsystem", new String[]{"sg"}, true),
	/**
	 * Package B (2026-12-06): 16 platforms on 11 libretro cores in the on-demand module core_retro_b
	 * ({@link #module()}). Consoles sharing a library have their own settings file ({@link #optionsCore()}).
	 * No ".bin" here: an ambiguous .bin goes to the existing detection / the platform chooser.
	 */
	WSWAN("ws", "Bandai WonderSwan", "beetle_wswan", new String[]{"ws"}, true),
	WSWANC("wsc", "Bandai WonderSwan Color", "beetle_wswan", new String[]{"wsc", "pc2"}, true),
	NGP("ngp", "Neo Geo Pocket", "beetle_ngp", new String[]{"ngp"}, true),
	NGPC("ngc", "Neo Geo Pocket Color", "beetle_ngp", new String[]{"ngc", "ngpc", "npc"}, true),
	PCE("pce", "PC Engine / TurboGrafx-16", "geargrafx", new String[]{"pce"}, true),
	/** CD games: .cue with its tracks or .chd; needs the player's System Card (LaunchCheck). */
	PCECD("pcecd", "PC Engine CD / TurboGrafx-CD", "geargrafx", new String[]{"cue", "chd"}, true),
	SGX("sgx", "SuperGrafx", "geargrafx", new String[]{"sgx"}, true),
	VB("vb", "Nintendo Virtual Boy", "beetle_vb", new String[]{"vb", "vboy"}, true),
	POKEMINI("pmini", "Pok\u00e9mon mini", "pokemini", new String[]{"min"}, true),
	A2600("a26", "Atari 2600", "stella", new String[]{"a26"}, true),
	A7800("a78", "Atari 7800", "prosystem", new String[]{"a78"}, true),
	A5200("a52", "Atari 5200", "atari800", new String[]{"a52"}, true),
	A800("a800", "Atari 800 / XL / XE", "atari800", new String[]{"atr", "xex", "xfd", "atx", "car", "cas", "dcm"}, true),
	LYNX("lynx", "Atari Lynx", "handy", new String[]{"lnx", "lyx"}, true),
	COLECO("col", "ColecoVision", "gearcoleco", new String[]{"col", "cv"}, true),
	INTV("intv", "Intellivision", "freeintv", new String[]{"int"}, true),
	/** Fairchild Channel F on FreeChaF (GPL-3.0): its built-in HLE BIOS runs without the console ROMs (home consoles stage, 2026-12-12). */
	CHANNELF("chf", "Fairchild Channel F", "freechaf", new String[]{"chf"}, true),
	/** Magnavox Odyssey 2 / Philips Videopac on O2EM (Artistic-2.0); needs the player's own o2rom.bin (home consoles stage, 2026-12-13). */
	ODYSSEY2("o2", "Magnavox Odyssey 2", "o2em", new String[]{"bin"}, true),
	/** Uzebox (open-source AVR console) on Uzem (MIT): no BIOS, games are .uze images (home consoles stage, 2026-12-13). */
	UZEBOX("uze", "Uzebox", "uzem", new String[]{"uze"}, true),
	/** Epoch Super Cassette Vision on compact MAME (BSD-3-Clause driver): launched through a .cmd file, BIOS zip scv.zip from the player (home consoles stage, 2026-12-13). */
	SCV("scv", "Epoch Super Cassette Vision", "mame_compact", new String[]{"bin", "rom"}, true),
	/** Philips CD-i on compact MAME (BSD-3-Clause driver): cdimono1.zip from the player. */
	CDI("cdi", "Philips CD-i", "mame_compact", new String[]{"chd", "cue", "iso"}, true),
	/** VTech V.Smile on compact MAME (BSD-3-Clause driver): vsmile.zip from the player. */
	VSMILE("vsmile", "VTech V.Smile", "mame_compact", new String[]{"bin"}, true),
	/** (Dev 2026-12-20, portable stage) Mega Duck / Cougar Boy on the compact MAME (nintendo/gb.cpp, BSD-3-Clause). */
	MEGADUCK("megaduck", "Mega Duck", "mame_compact", new String[]{"bin"}, false),
	/** (Dev 2026-12-20, portable stage) Tiger Game.com on the compact MAME (tiger/gamecom.cpp, BSD-3-Clause); BIOS gamecom.zip from the player. */
	GAMECOM("gamecom", "Tiger Game.com", "mame_compact", new String[]{"tgc", "bin"}, true),
	/** (Dev, owner 2026-12-20 16:40) Watara Supervision on the compact MAME (svision/svision.cpp, GPL-2.0+ by the owner's decision); no BIOS. */
	SUPERVISION("svision", "Watara Supervision", "mame_compact", new String[]{"sv", "bin"}, true),
	/** (Dev, owner 2026-12-20 16:40) Bit Corp Gamate on the compact MAME (bitcorp/gamate.cpp, GPL-2.0+ by the owner's decision); BIOS gamate.zip from the player. */
	GAMATE("gamate", "Bit Corp Gamate", "mame_compact", new String[]{"bin"}, true),
	/** (Dev 2026-12-20, retro computers) Sega SC-3000 on the compact MAME (sega/sg1000.cpp, BSD-3-Clause); no BIOS. Its
	 * cartridges (".sc"). REPAIR-05 (F-018): a physical keyboard reaches the machine (MbArcadeActivity.dispatchKeyEvent,
	 * RetroKeys); the arcade screen has no on-screen keyboard yet (a UI addition: owner's prototype first). */
	SC3000("sc3000", "Sega SC-3000", "mame_compact", new String[]{"sc"}, true),
	/** (Dev 2026-12-20, retro computers) on the compact MAME (BSD-3-Clause drivers), EXPERIMENTAL: the player's ROM set
	 * zip in system/mame/roms; typing needs a physical keyboard (the arcade screen has no on-screen keyboard).
	 * BBC Micro (acorn/bbcb.cpp), NEC PC-8801 mkII SR (nec/pc8801.cpp, imperfect timing), Sharp X68000 (sharp/x68k.cpp,
	 * imperfect graphics). A ".d88" goes to the PC-88 or the PC-98 by its media type (RetroImporter). */
	BBC("bbc", "Acorn BBC Micro", "mame_compact", new String[]{"ssd", "dsd"}, true),
	PC88("pc88", "NEC PC-8801", "mame_compact", new String[]{"d88", "88d"}, true),
	X68K("x68k", "Sharp X68000", "mame_compact", new String[]{"xdf", "hdm", "2hd"}, true),
	/** Amiga CD32 on PUAE (GPL-2.0): model fixed to CD32; the player's Kickstart is optional (AROS fallback) (home consoles stage, 2026-12-13). */
	CD32("cd32", "Amiga CD32", "puae", new String[]{"cue", "iso", "chd", "ccd", "nrg", "mds", "m3u"}, true),
	/** Commodore CDTV on PUAE: model fixed to CDTV. */
	CDTV("cdtv", "Commodore CDTV", "puae", new String[]{"cue", "iso", "chd", "ccd", "nrg", "mds", "m3u"}, true),
	/** Atari Jaguar CD on Virtual Jaguar (GPL-3.0): the HLE boot (no Atari BIOS). */
	JAGUARCD("jagcd", "Atari Jaguar CD", "virtualjaguar", new String[]{"cue", "cdi", "chd"}, true),
	/** NEC PC-FX on Beetle PC-FX (Mednafen, GPL-2.0+); needs the player's own pcfx.rom (home consoles stage, 2026-12-13). */
	PCFX("pcfx", "NEC PC-FX", "beetle_pcfx", new String[]{"cue", "chd", "m3u"}, true),
	/** Sega 32X on BlastEm (GPL-3.0, libretro fork): needs the player's own 32X_G_BIOS.bin, 32X_M_BIOS.bin, 32X_S_BIOS.bin (home consoles stage, 2026-12-14). */
	SEGA32X("32x", "Sega 32X", "blastem", new String[]{"32x"}, true),
	/** Sega Pico on BlastEm (GPL-3.0): no BIOS (home consoles stage, 2026-12-14). */
	PICO("pico", "Sega Pico", "blastem", new String[]{"pico"}, true),
	/**
	 * Package C (2026-12-07). Sega CD runs on the Mega Drive's ClownMDEmu (base install, its own open
	 * boot ROM, no Sega BIOS); the others are in the on-demand module core_retro_c ({@link #module()}).
	 * Discs are told apart by their content (RetroImporter.detect): a .cue or .iso is never guessed.
	 */
	SEGACD("scd", "Sega CD / Mega CD", "clownmdemu", new String[]{"cue", "iso", "chd"}, true),
	SATURN("sat", "Sega Saturn", "yabause", new String[]{"cue", "iso", "m3u", "chd"}, true),
	/** Neo Geo AES / MVS cartridges as .neo files (Geolith); needs the player's BIOS zip (LaunchCheck). */
	NEOGEO("neo", "Neo Geo AES / MVS", "geolith", new String[]{"neo"}, true),
	NEOCD("ngcd", "Neo Geo CD", "neocd", new String[]{"cue", "chd"}, true),
	JAGUAR("jag", "Atari Jaguar", "virtualjaguar", new String[]{"j64", "jag"}, true),
	/**
	 * Package D (2026-12-07): home computers, Vectrex and PICO-8 in the on-demand module core_retro_d.
	 * ".tap" is both a C64 and a Spectrum tape: the C64's has the header "C64-TAPE-RAW".
	 * A PICO-8 cartridge is a .p8 text or a ".p8.png" picture ({@link #candidates}).
	 */
	C64("c64", "Commodore 64", "vice_x64sc", new String[]{"d64", "t64", "prg", "p00", "crt", "tap", "g64", "d81", "d71"}, true),
	/** (Dev 2026-12-20, retro computers) Commodore 128, VIC-20, Plus/4 / C16: VICE x128 / xvic / xplus4 (core_retro_d),
	 * the player's Commodore ROMs in system/vice/&lt;C128|VIC20|PLUS4&gt;. A ".prg" goes by its load address
	 * (RetroImporter); disk and tape images stay the C64's. */
	C128("c128", "Commodore 128", "vice_x128", new String[]{"prg"}, true),
	VIC20("vic20", "Commodore VIC-20", "vice_xvic", new String[]{"prg", "20", "40", "60", "a0", "b0"}, true),
	PLUS4("plus4", "Commodore Plus/4", "vice_xplus4", new String[]{"prg"}, true),
	/** (Dev 2026-12-20, retro computers) Atari ST / STE on Hatari (core_retro_d) with the free EmuTOS built in; a
	 * player's own tos.img in the system folder is used instead. No .ipf (the capsimage library is left out). */
	ATARIST("atarist", "Atari ST", "hatari", new String[]{"st", "msa", "stx", "dim"}, true),
	/** (Dev 2026-12-20, retro computers) NEC PC-9801 on NP2kai (core_retro_d, built without fmgen); the player's BIOS
	 * and font in system/np2kai. Floppy and hard disk images. */
	PC98("pc98", "NEC PC-9801", "np2kai", new String[]{"d88", "88d", "d98", "98d", "fdi", "hdm", "nfd", "fdd", "hdi", "nhd", "thd", "hdn"}, true),
	/** (Dev 2026-12-20, owner 21:54) PC engines: no category and no file types of their own. A game of the PC category
	 * opens in one of them only when its folder is that engine's game (app PcEngines), else in the PC emulator. */
	DOOM("doom", "Doom (PrBoom)", "prboom", new String[0], true),
	QUAKE("quake", "Quake (TyrQuake)", "tyrquake", new String[0], true),
	/** (Dev 2026-12-20) id Tech 4: Doom 3 / Resurrection of Evil on boom3 (dhewm3 libretro, OpenGL ES 3). */
	DOOM3("doom3", "Doom 3 (dhewm3)", "boom3", new String[0], true),
	TIC80("tic80", "TIC-80", "tic80", new String[0], true),
	ONSCRIPTER("onscripter", "NScripter (ONScripter)", "onscripter", new String[0], true),
	EASYRPG("easyrpg", "RPG Maker 2000 / 2003 (EasyRPG)", "easyrpg", new String[0], true),
	/** (Dev 2026-12-20, retro computers) Classic Macintosh (Mac II) on Mini vMac (core_retro_d): the player's MacII.ROM
	 * and system disk; disk images with an HFS volume (RetroImporter). */
	MAC("mac", "Apple Macintosh", "minivmac", new String[]{"dsk", "img", "hvf"}, true),
	AMIGA("amiga", "Amiga", "puae", new String[]{"adf", "adz", "dms", "ipf", "hdf", "hdz", "lha", "m3u"}, true),
	ZX("zx", "ZX Spectrum", "fuse", new String[]{"tzx", "tap", "z80", "sna", "szx", "rzx", "scl", "trd"}, true),
	/** Needs the player's Vectrex system ROM (vectrex.bin, 8 KB): Emuvo ships none. */
	VECTREX("vec", "Vectrex", "vecx", new String[]{"vec", "gam"}, false),
	PICO8("p8", "PICO-8", "fake08", new String[]{"p8"}, true),
	/** (Dev 2026-12-20, portable list) Arduboy on Arduous (module core_retro_d); the player's .hex games. */
	ARDUBOY("arduboy", "Arduboy", "arduous", new String[]{"hex"}, true),
	/** (Dev 2026-12-20, portable list) Dreamcast VMU games on VeMUlator (module core_retro_d). */
	VMU("vmu", "Dreamcast VMU", "vemulator", new String[]{"vms", "dci"}, true),
	/** (Dev 2026-12-22) MediaTek MRE / Vogins VRE feature-phone apps on VxpEmu (module core_retro_d); no firmware. */
	MRE("mre", "MediaTek MRE (VXP)", "vxpemu", new String[]{"vxp", "axf"}, true),
	/** (Dev 2026-12-22) Korean feature-phone apps (WIPI / SKVM, G-NEX .sgs, BREW) on WIE (module core_retro_d): a .zip
	 * with a WIPI app's files is recognised by its contents (RetroImporter); no firmware. */
	WIE("wie", "WIPI / SKVM (WIE)", "wie", new String[]{"sgs"}, false),
	/** Amstrad CPC on CrocoDS; needs the player's CPC 6128 firmware and AMSDOS (Emuvo ships neither). */
	CPC("cpc", "Amstrad CPC", "crocods", new String[]{"dsk", "sna", "kcr"}, true),
	/**
	 * Package C+D completion (2026-12-07): MSX / MSX2 on openMSX's libretro core with C-BIOS (free;
	 * real machines need the player's system ROMs) and Apple II on AppleWin's libretro core (Emuvo ships
	 * no Apple firmware: the player's ROMs in system/applewin, LaunchCheck). Both in core_retro_d.
	 * ".dsk" is also the CPC's: the content decides (RetroImporter.detect: a CPC header, an Apple disk
	 * of 140 KB, an MSX disk with a FAT boot sector); ".cas" is also the Atari 800's ("fUJI" header).
	 */
	MSX("msx", "MSX / MSX2", "openmsx", new String[]{"rom", "mx1", "mx2", "dsk", "di1", "di2", "dmk", "xsa", "cas", "m3u"}, true),
	APPLE2("a2", "Apple II", "applewin", new String[]{"dsk", "do", "po", "nib", "woz", "2mg", "hdv"}, true),
	/**
	 * Package C: Arcade on a compact MAME (only the drivers of tools/cores/mame/drivers.txt; module core_arcade,
	 * test builds only until the owner confirms its licence audit: {@link #arcadeEnabled}). A game is the
	 * .zip of its ROM set named as MAME names it (assets/arcade_games.txt); never shipped.
	 */
	ARCADE("arcade", "Arcade", "mame_compact", new String[]{"zip"}, true),
	/**
	 * Package D: adventure games on ScummVM (module core_scummvm). A game is its folder, added from the
	 * library's ScummVM category (RetroImporter.importScummvmFolder); ScummVM detects the game in it.
	 * No file type of its own for the importer.
	 */
	SCUMMVM("scummvm", "ScummVM", "scummvm", new String[]{}, true),
	/**
	 * Windows games of the PC prototype (core_pc: Wine, Box64, DXVK). Only in builds with that module
	 * ({@link #pcEnabled}); games are added on core_pc's own list (no file types for the importer).
	 */
	WINDOWS("win", "Windows (PC)", "emuvo_pc", new String[]{}, true);

	/** Internal id: stored with every game, never shown and never changed. */
	public final String id;
	/**
	 * Name shown on screen, the same everywhere: library filters, adding a game, platform menus.
	 * Display only; games are tied to {@link #id}.
	 */
	public final String title;
	/** libretro core name; the library file is lib&lt;core&gt;_libretro_android.so */
	public final String core;
	public final String[] extensions;
	public final boolean landscape;

	Platform(String id, String title, String core, String[] extensions, boolean landscape) {
		this.id = id;
		this.title = title;
		this.core = core;
		this.extensions = extensions;
		this.landscape = landscape;
	}

	public String coreLibrary() {
		return "lib" + core + "_libretro_android.so";
	}

	/**
	 * Name of this console's emulator settings (the file coreopts/&lt;name&gt;.json and the probe's
	 * list): the core's name, except for consoles that share a library with another console
	 * (package A: Game Boy / Game Boy Color with the GBA's mGBA, Game Gear / SG-1000 with the
	 * Master System's Gearsystem), whose values must not change the other console's
	 * ("mgba@gb": settings of the Game Boy, library libmgba). GBA and Master System keep the plain
	 * core name, so their saved settings stay where they are.
	 */
	public String optionsCore() {
		switch (this) {
			case GB: return "mgba@gb";
			case GBC: return "mgba@gbc";
			case GG: return "gearsystem@gg";
			case SG1000: return "gearsystem@sg";
			// package B: the second / third console of a shared library
			case WSWANC: return "beetle_wswan@wsc";
			case NGPC: return "beetle_ngp@ngc";
			case PCECD: return "geargrafx@cd";
			case SEGA32X: return "blastem@32x";
			case PICO: return "blastem@pico";
			// home consoles stage: the CD consoles of PUAE / Virtual Jaguar keep their own settings
			case CD32: return "puae@cd32";
			case CDTV: return "puae@cdtv";
			case JAGUARCD: return "virtualjaguar@cd";
			case SGX: return "geargrafx@sgx";
			case A5200: return "atari800@5200";
			// package C: Sega CD's own settings, not the Mega Drive's
			case SEGACD: return "clownmdemu@scd";
			default: return core;
		}
	}

	/** The library's core name of a settings name ("mgba@gb" -> "mgba"). */
	public static String libraryCore(String optionsCore) {
		if (optionsCore == null) return null;
		int at = optionsCore.indexOf('@');
		return at < 0 ? optionsCore : optionsCore.substring(0, at);
	}

	/** Play Feature Delivery module that contains the core, or null if it is in the base APK. */
	public String module() {
		switch (this) {
			case PSP: return "core_psp";
			case PS2: return "core_ps2";
			case GAMECUBE:
			case WII: return "core_dolphin";
			case N64: return "core_n64";
			case NDS: return "core_nds";
			case N3DS: return "core_3ds";
			case VITA: return "core_vita";
			case WIIU: return "core_wiiu";
			case PS3: return "core_ps3";
			case SYMBIAN: return "core_symbian";
			case DREAMCAST:
			case NAOMI:
			case NAOMI2:
			case ATOMISWAVE:
			case SYSTEMSP: return "core_dc";
			case NAMCO246: return "core_ps2"; // Play!'s libretro core is in the PS2 module
			case XBOX360: return "core_x360";
			default:
				if (isPackageB()) return PACKAGE_B_MODULE;
				if (this == ARCADE || isMameConsole()) return "core_arcade";
				if (this == SCUMMVM) return "core_scummvm";
				if (isPackageC()) return this == SEGACD ? null : PACKAGE_C_MODULE;
				if (isPackageD()) return PACKAGE_D_MODULE;
				return null;
		}
	}

	/** On-demand modules of package C+D's cores (Play Feature Delivery). */
	public static final String PACKAGE_C_MODULE = "core_retro_c";
	public static final String PACKAGE_D_MODULE = "core_retro_d";

	/** One of package C's platforms (Sega CD on the base install's ClownMDEmu, the rest in core_retro_c). */
	public boolean isPackageC() {
		return this == SEGACD || this == SATURN || this == NEOGEO || this == NEOCD || this == JAGUAR || this == JAGUARCD || this == ARCADE;
	}

	/** One of package D's platforms (core_retro_d). */
	public boolean isPackageD() {
		return this == C64 || this == AMIGA || this == ZX || this == VECTREX || this == PICO8 || this == CPC
				|| this == C128 || this == VIC20 || this == PLUS4 || this == ATARIST || this == MAC || this == PC98 || this == DOOM || this == QUAKE || this == DOOM3 || this == TIC80 || this == EASYRPG || this == ONSCRIPTER
				|| this == MSX || this == APPLE2 || this == CD32 || this == CDTV || this == ARDUBOY || this == VMU || this == MRE || this == WIE;
	}

	/** NAOMI, NAOMI 2, Atomiswave, System SP: arcade boards run by the Dreamcast's Flycast engine. */
	public boolean isFlycastArcade() {
		return this == NAOMI || this == NAOMI2 || this == ATOMISWAVE || this == SYSTEMSP;
	}

	/** A console run by compact MAME in the Arcade process (a .cmd file names the machine and the media). */
	public boolean isMameConsole() {
		return this == SCV || this == CDI || this == VSMILE || this == MEGADUCK || this == GAMECOM || this == SUPERVISION || this == GAMATE || this == SC3000
				|| this == BBC || this == PC88 || this == X68K;
	}

	/** The MAME command line (machine and media slot) of such a console, or null. */
	public String mameMachine() {
		switch (this) {
			case SCV: return "scv -cart";
			case CDI: return "cdimono1 -cdrom";
			case VSMILE: return "vsmile -cart";
			case MEGADUCK: return "megaduck -cart";
			case GAMECOM: return "gamecom -cart1";
			case SUPERVISION: return "svision -cart";
			case GAMATE: return "gamate -cart";
			case SC3000: return "sc3000 -cart";
			case BBC: return "bbcb -flop1";
			case PC88: return "pc8801mk2sr -flop1";
			case X68K: return "x68000 -flop1";
			default: return null;
		}
	}

	/** Package D: ScummVM in its own on-demand module (not core_retro_d). */
	public boolean isScummvm() {
		return this == SCUMMVM;
	}

	/** Computers played with a keyboard: the on-screen keyboard button is shown in the game. */
	public boolean hasKeyboard() {
		return this == C64 || this == AMIGA || this == ZX || this == CPC || this == SCUMMVM || this == MSX || this == APPLE2
				|| this == C128 || this == VIC20 || this == PLUS4 || this == ATARIST || this == MAC || this == PC98;
	}

	/** Computers with a mouse: the virtual mouse is offered in the game. */
	public boolean hasMouse() {
		return this == AMIGA || this == SCUMMVM || this == ATARIST || this == MAC || this == PC98;
	}

	/** On-demand module of package B's cores (Play Feature Delivery, core_retro_b). */
	public static final String PACKAGE_B_MODULE = "core_retro_b";

	/** One of package B's 16 platforms (cores in {@link #PACKAGE_B_MODULE}). */
	public boolean isPackageB() {
		switch (this) {
			case WSWAN: case WSWANC: case NGP: case NGPC: case PCE: case PCECD: case SGX: case VB:
			case POKEMINI: case A2600: case A7800: case A5200: case A800: case LYNX: case COLECO: case INTV: case CHANNELF: case ODYSSEY2: case UZEBOX: case PCFX: case SEGA32X: case PICO:
				return true;
			default:
				return false;
		}
	}

	/** Second PS2 core (test builds): ARMSX2, needs a user-provided BIOS. */
	public static final String PS2_ARMSX2_MODULE = "core_ps2_armsx2";

	/** Set by the host at start: this build has the PC prototype module (core_pc). */
	public static volatile boolean pcEnabled = false;

	/** Set by the host at start: this build has the compact MAME module (core_arcade). */
	public static volatile boolean arcadeEnabled = false;

	/** Set by the host at start (its build's N64 flag). */
	public static volatile boolean n64Enabled = true;

	/**
	 * Release 1.0 (owner, 2026-12-07/08): the platforms of this build's edition (editions.json, through
	 * common's BuildConfig.PLATFORMS: the same in every process). Production: the 12 approved ones;
	 * development: all ("*"). A platform outside it is not offered, imported or started anywhere.
	 */
	private static final java.util.Set<String> EDITION_PLATFORMS =
			new java.util.HashSet<>(java.util.Arrays.asList(BuildConfig.PLATFORMS.split(",")));

	/** The edition lets this platform in (editions.json). */
	/** this process runs 64-bit ARM (every engine there); false on a 32-bit device */
	public static final boolean ABI64 = is64();

	private static boolean is64() {
		try {
			return android.os.Process.is64Bit();
		} catch (Throwable t) { // JVM unit tests: no Android there
			return true;
		}
	}
	/** stage 1 of 32-bit ARM (armeabi-v7a, pipeline.sh ABI32=1): Java and the base libretro systems */
	public static final java.util.Set<String> ABI32_PLATFORMS = new java.util.HashSet<>(java.util.Arrays.asList(
			BuildConfig.ABI32_PLATFORMS.split(",")));

	public boolean inEdition() {
		return EDITION_PLATFORMS.contains("*") || EDITION_PLATFORMS.contains(id);
	}

	/** DOS is in the edition (kept for its callers; the same as DOS.inEdition()). */
	public static final boolean dosEnabled = BuildConfig.DOS_ENABLED;

	/**
	 * The edition (editions.json), then the build's own switches: Windows (pcEnabled), Arcade
	 * (arcadeEnabled), N64 (n64Enabled).
	 */
	public boolean isEnabledInThisBuild() {
		if (!inEdition()) return false;
		// (owner 2026-12-15) a 32-bit device (his TV box): only the systems built for armeabi-v7a so far
		// REPAIR-05 (B-023): the PC section is listed for 32-bit as "windows" (tools/mac/pipeline.sh), not by its id "win";
		// pcEnabled already holds that 32-bit rule (EmulatorApplication), so WINDOWS is decided by pcEnabled alone
		if (!ABI64 && !ABI32_PLATFORMS.contains(id) && this != WINDOWS) return false;
		if (this == WINDOWS) return pcEnabled;
		if (this == ARCADE || isMameConsole()) return arcadeEnabled;
		return this != N64 || n64Enabled;
	}

	/** (Dev 2026-12-20) A PC engine: started from the PC category only (PcEngines), no category of its own. */
	public boolean isPcEngine() {
		return this == DOOM || this == QUAKE || this == DOOM3 || this == TIC80 || this == EASYRPG || this == ONSCRIPTER;
	}

	public static List<Platform> enabledValues() {
		List<Platform> list = new ArrayList<>();
		// (Windows games are not a console: no core options, controls or importer; the library adds
		// their category itself)
		for (Platform p : values()) if (p.isEnabledInThisBuild() && p != WINDOWS && !p.isPcEngine()) list.add(p);
		return list;
	}

	/** Some games or the core itself may need a console BIOS supplied by the user. */
	public boolean needsBios() {
		// (package B: PC Engine CD's System Card, ColecoVision's OS-7, Intellivision's EXEC / GROM)
		// (package C+D: Neo Geo's BIOS zip and the Vectrex system ROM are required; Saturn, Neo Geo CD,
		// Amiga use a player's BIOS when there is one, else their built-in free replacement)
		return this == PSX || this == NDS || this == DREAMCAST || isFlycastArcade() || this == PS2 || this == PCECD || this == COLECO || this == INTV
				|| this == NEOGEO || this == VECTREX || this == SATURN || this == NEOCD || this == AMIGA || this == CPC
				// (C+D completion: the Apple II's firmware is the player's; MSX starts on the built-in C-BIOS)
				|| this == APPLE2
				// (home consoles stage: these need the player's own BIOS)
				|| this == ODYSSEY2 || this == PCFX || this == SEGA32X || isMameConsole() && this != MEGADUCK && this != SUPERVISION && this != SC3000 /* (no BIOS) */
				// (Dev 2026-12-20) the player's Commodore ROMs
				|| this == C128 || this == VIC20 || this == PLUS4 || this == MAC || this == PC98
				// REPAIR-05 (B-007): Fuse runs 48K games on the player's own fuse/48.rom (SettingsPages.requiredBios(ZX))
				|| this == ZX;
	}

	/**
	 * A gamepad's left stick also presses the d-pad (diagonals too): on by default for systems
	 * whose games are played with the d-pad, where the stick would otherwise do nothing.
	 * Settings → Controls → gamepad changes it per system.
	 */
	public boolean stickAsDpad(android.content.Context c) {
		// (Java: on by default too — its left stick presses 2 / 8 / 4 / 6, UI-46)
		boolean def = this == GBA || this == SNES || this == MEGADRIVE || this == PSX || this == NDS || this == JAVA
				|| this == NES || this == GB || this == GBC || this == SMS || this == GG || this == SG1000
				|| (isPackageB() && this != A5200)
				// (not the Jaguar: its left stick's up is keypad 9, GamepadView)
				|| this == SEGACD || this == SATURN || this == NEOGEO || this == NEOCD
				|| this == C64 || this == ZX || this == PICO8 || this == CPC || this == ARCADE || this == MSX || this == ARDUBOY || this == VMU || this == MRE || this == WIE
				|| this == C128 || this == VIC20 || this == PLUS4 || this == ATARIST;
		return Prefs.of(c)
				.getBoolean("mb_stick_dpad_" + id, def);
	}

	public void setStickAsDpad(android.content.Context c, boolean on) {
		Prefs.of(c).edit()
				.putBoolean("mb_stick_dpad_" + id, on).apply();
	}

	/** Uses an analog stick instead of a digital d-pad on the touch controller. */
	public boolean analogStick() {
		// (package B: the Atari 5200's controller is an analog joystick)
		// (package D: the Vectrex's controller is an analog stick)
		// (C+D completion: the Apple II's joystick is analog: its two paddles)
		return this == N64 || this == GAMECUBE || this == DREAMCAST || this == PS2 || this == A5200 || this == VECTREX
				|| this == APPLE2 || this == XBOX360 || this == N3DS || this == VITA || this == WIIU || this == PS3;
	}

	public boolean isRetro() {
		return core != null;
	}

	/**
	 * The game sound of this console (Settings → Emulators → a console → Sound; settings v2: each
	 * console its own). Not chosen yet: the old one switch for every console ("mb_sound").
	 */
	public static boolean gameSound(android.content.Context c, Platform p) {
		android.content.SharedPreferences s = Prefs.of(c);
		boolean all = s.getBoolean("mb_sound", true);
		return p == null ? all : s.getBoolean("mb_sound_" + p.id, all);
	}

	public static void setGameSound(android.content.Context c, Platform p, boolean on) {
		Prefs.of(c).edit().putBoolean("mb_sound_" + p.id, on).apply();
	}

	/** The console's own choice removed: it follows the old common switch again. */
	public static void resetGameSound(android.content.Context c, Platform p) {
		Prefs.of(c).edit().remove("mb_sound_" + p.id).apply();
	}

	public static Platform byId(String id) {
		for (Platform p : values()) {
			if (p.id.equals(id)) return p;
		}
		return null;
	}

	public static String extensionOf(String name) {
		if (name == null) return "";
		int dot = name.lastIndexOf('.');
		return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	/** All platforms that accept this file extension. Empty if unsupported. */
	public static List<Platform> candidates(String fileName) {
		String ext = extensionOf(fileName);
		List<Platform> list = new ArrayList<>();
		// package D: a PICO-8 cartridge saved as a picture (the game hidden in the image's pixels)
		if (ext.equals("png")) {
			if (fileName.toLowerCase(Locale.ROOT).endsWith(".p8.png") && PICO8.isEnabledInThisBuild()) list.add(PICO8);
			return list;
		}
		for (Platform p : values()) {
			if (!p.isEnabledInThisBuild()) continue;
			for (String e : p.extensions) {
				if (e.equals(ext)) {
					list.add(p);
					break;
				}
			}
		}
		return list;
	}

	/**
	 * Extensions that are only parts of a disc named by its .cue / .gdi and never imported alone:
	 * audio tracks (.wav, .ogg, the .raw tracks of a Dreamcast .gdi), subchannel data, LibCrypt .sbi.
	 */
	public static boolean isCompanionOnly(String ext) {
		return ext.equals("wav") || ext.equals("ogg") || ext.equals("sub") || ext.equals("sbi") || ext.equals("raw");
	}

		/**
	 * The full name for the library's row when «Короткие названия платформ» is off (owner, 2026-12-14: PS1, PS2 and
	 * PSP stayed short there, their titles are already the short ones). Only this row; elsewhere {@link #title}.
	 */
	public String fullTitle() {
		switch (this) {
			case PSX: return "PlayStation";
			case PS2: return "PlayStation 2";
			case PSP: return "PlayStation Portable";
			default: return title;
		}
	}

/**
	 * The short name (owner, 2026-12-12 01:07: Settings → Platforms on the home screen → «Короткие названия платформ»):
	 * PSP, N64, GBA… The full title where it is already short.
	 */
	public String shortTitle() {
		switch (this) {
			case GBA: return "GBA";
			case MEGADRIVE: return "MD";
			case SNES: return "SNES";
			case N64: return "N64";
			case NDS: return "NDS";
			case N3DS: return "3DS";
			case VITA: return "VITA";
			case WIIU: return "WII U";
			case PS3: return "PS3";
			case SYMBIAN: return "N-GAGE";
			case DREAMCAST: return "DC";
			case NAOMI: return "NAOMI";
			case NAOMI2: return "NAOMI 2";
			case ATOMISWAVE: return "AW";
			case SYSTEMSP: return "SP";
			case NAMCO246: return "246";
			case XBOX360: return "X360";
			case GAMECUBE: return "GC";
			case WII: return "Wii";
			case DOS: return "DOS";
			case NES: return "NES";
			case GB: return "GB";
			case GBC: return "GBC";
			case SMS: return "SMS";
			case GG: return "GG";
			case SG1000: return "SG-1000";
			case WSWAN: return "WS";
			case WSWANC: return "WSC";
			case NGP: return "NGP";
			case NGPC: return "NGPC";
			case PCE: return "PCE";
			case PCECD: return "PCE CD";
			case SGX: return "SGX";
			case VB: return "VB";
			case POKEMINI: return "Mini";
			case A2600: return "2600";
			case A7800: return "7800";
			case A5200: return "5200";
			case A800: return "A800";
			case LYNX: return "Lynx";
			case COLECO: return "CV";
			case INTV: return "INTV";
			case CHANNELF: return "CH.F";
			case ODYSSEY2: return "ODY2";
			case UZEBOX: return "UZE";
			case PCFX: return "PC-FX";
			case SEGA32X: return "32X";
			case PICO: return "PICO";
			case SCV: return "SCV";
			case CDI: return "CD-i";
			case VSMILE: return "V.SMILE";
			case MEGADUCK: return "DUCK";
			case GAMECOM: return "GAME.COM";
			case SUPERVISION: return "SV";
			case GAMATE: return "GAMATE";
			case SC3000: return "SC-3000";
			case BBC: return "BBC";
			case PC88: return "PC-88";
			case X68K: return "X68000";
			case CD32: return "CD32";
			case CDTV: return "CDTV";
			case JAGUARCD: return "JAG CD";
			case SEGACD: return "SCD";
			case SATURN: return "Saturn";
			case NEOGEO: return "NEO";
			case NEOCD: return "NGCD";
			case JAGUAR: return "Jaguar";
			case C64: return "C64";
			case C128: return "C128";
			case VIC20: return "VIC-20";
			case PLUS4: return "PLUS/4";
			case ATARIST: return "ST";
			case MAC: return "MAC";
			case PC98: return "PC-98";
			case DOOM: return "DOOM";
			case QUAKE: return "QUAKE";
			case DOOM3: return "DOOM 3";
			case TIC80: return "TIC-80";
			case EASYRPG: return "RPG MAKER";
			case ONSCRIPTER: return "NSCRIPTER";
			case ZX: return "ZX";
			case MSX: return "MSX";
			case APPLE2: return "A2";
			case WINDOWS: return "PC";
			default: return title;
		}
	}
}
