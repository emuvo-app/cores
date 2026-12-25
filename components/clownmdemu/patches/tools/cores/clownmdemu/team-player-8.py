#!/usr/bin/env python3
# Emuvo patch of clownmdemu-libretro (AGPL-3.0, like the core): (owner, 2026-12-13: as many players as the original
# console) a Team Player in each of the Mega Drive's two ports, up to 8 players (Hyper Dunk / Double Dribble: The
# Playoff Edition, Egawa Suguru's Super League CD). The core already keeps one Team Player per port, but both read
# controllers 0-3: the one in port 2 now reads controllers 4-7 (libretro ports 4-7). Nothing is added to the save
# state (the first controller is passed on the read). Usage: team-player-8.py <clownmdemu-libretro source dir>
import sys, os
core = os.path.join(sys.argv[1], 'common', 'core', 'source')
marker = '/* Emuvo: Team Player in port 2 reads controllers 4-7 */'

def patch(name, pairs):
    p = os.path.join(core, name)
    s = open(p).read()
    if marker in s:
        return
    for old, new in pairs:
        if s.count(old) != 1:
            sys.exit('team-player-8: %s: not found: %s' % (name, old[:60]))
        s = s.replace(old, new)
    open(p, 'w').write(s)

patch('controller-multitap-sega.h', [
    ('cc_u8f ControllerMultitapSega_Read(ControllerMultitapSega *multitap, Controller_Callback callback, const void *user_data);',
     marker + '\ncc_u8f ControllerMultitapSega_Read(ControllerMultitapSega *multitap, cc_u8f first_controller, Controller_Callback callback, const void *user_data);'),
])
patch('controller-multitap-sega.c', [
    ('static cc_u8f ControllerMultitapSega_GetNybble(ControllerMultitapSega* const multitap, const Controller_Callback callback, const void* const user_data)',
     marker + '\nstatic cc_u8f ControllerMultitapSega_GetNybble(ControllerMultitapSega* const multitap, const cc_u8f first_controller, const Controller_Callback callback, const void* const user_data)'),
    ('			return ControllerMultitapSega_GetButtonNybble(callback, user_data, controller_index, buttons[button_index]);',
     '			return ControllerMultitapSega_GetButtonNybble(callback, user_data, first_controller + controller_index, buttons[button_index]);'),
    ('cc_u8f ControllerMultitapSega_Read(ControllerMultitapSega* const multitap, const Controller_Callback callback, const void* const user_data)\n{\n	return (multitap->tl_bit << 4) | ControllerMultitapSega_GetNybble(multitap, callback, user_data);',
     'cc_u8f ControllerMultitapSega_Read(ControllerMultitapSega* const multitap, const cc_u8f first_controller, const Controller_Callback callback, const void* const user_data)\n{\n	return (multitap->tl_bit << 4) | ControllerMultitapSega_GetNybble(multitap, first_controller, callback, user_data);'),
])
patch('controller-manager.c', [
    ('			return ControllerMultitapSega_Read(&manager->state.sega_multitaps[port_index], callback, user_data);',
     '			' + marker + '\n			return ControllerMultitapSega_Read(&manager->state.sega_multitaps[port_index], port_index * 4, callback, user_data);'),
])
print('team-player-8: applied')
