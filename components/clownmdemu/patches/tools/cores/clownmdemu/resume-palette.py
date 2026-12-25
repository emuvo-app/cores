#!/usr/bin/env python3
# Emuvo patch of clownmdemu-libretro (AGPL-3.0, like the core): after a state is loaded, the
# frontend's colour table is rebuilt from the loaded CRAM. The table is only filled when the game
# writes CRAM, so a state loaded into a freshly started core (Emuvo's "continue where you left
# off") drew everything with the colours of the game's start: a black screen (owner's phone,
# 2026-11-22, Mig-29 Fighter Pilot). Usage: resume-palette.py <clownmdemu-libretro source dir>
import sys, os
p = os.path.join(sys.argv[1], 'source', 'libretro-interface.c')
s = open(p).read()
marker = '/* Emuvo: colours from the loaded CRAM */'
if marker not in s:
    old = '''	ClownMDEmu_LoadState(&clownmdemu, &serialised_state->clownmdemu);
	CDReader_LoadState(&cd_reader, &serialised_state->cd_reader);
	return true;'''
    new = '''	ClownMDEmu_LoadState(&clownmdemu, &serialised_state->clownmdemu);
	CDReader_LoadState(&cd_reader, &serialised_state->cd_reader);

	''' + marker + '''
	if (clownmdemu_callbacks.colour_updated != NULL)
	{
		cc_u16f i;

		for (i = 0; i < CC_COUNT_OF(clownmdemu.vdp.state.cram); ++i)
		{
			const cc_u16f colour = clownmdemu.vdp.state.cram[i];

			/* as VDP's WriteAndIncrement: normal, shadow and highlight colour */
			clownmdemu_callbacks.colour_updated((void*)clownmdemu_callbacks.user_data, (0 << 6) + i, colour | ((colour & 0x888) >> 3));
			clownmdemu_callbacks.colour_updated((void*)clownmdemu_callbacks.user_data, (1 << 6) + i, colour >> 1);
			clownmdemu_callbacks.colour_updated((void*)clownmdemu_callbacks.user_data, (2 << 6) + i, 0x888 + (colour >> 1));
		}
	}
	return true;'''
    if old not in s:
        sys.exit('resume-palette: retro_unserialize not found')
    s = s.replace(old, new)
    open(p, 'w').write(s)
print('resume-palette: applied')
