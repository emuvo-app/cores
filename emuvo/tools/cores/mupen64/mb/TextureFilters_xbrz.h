/*
 * Emuvo: stand-in for GLideN64's TextureFilters_xbrz.h. xBRZ (HqMAME) is GPL-3.0 only and the
 * N64 process (:n64) must hold no GPL-3.0 code next to GLideN64 (GPL-2.0 only), so xBRZ is not
 * built (TextureFilters_xbrz.cpp is left out). The xBRZ texture filters of GLideN64 become a
 * plain nearest-neighbour enlargement. Written for Emuvo; MIT licence.
 */
#ifndef MB_XBRZ_STANDIN_H
#define MB_XBRZ_STANDIN_H
#include <cstddef>
#include <cstdint>

namespace xbrz {
enum class ColorFormat { RGB, ARGB, ARGB_UNBUFFERED, ABGR };

inline void init() {}

inline void scale(size_t factor, const uint32_t* src, uint32_t* trg, int srcWidth, int srcHeight, ColorFormat) {
	const int f = static_cast<int>(factor);
	const int w = srcWidth * f;
	for (int y = 0; y < srcHeight * f; y++) {
		const uint32_t* s = src + static_cast<size_t>(y / f) * srcWidth;
		uint32_t* d = trg + static_cast<size_t>(y) * w;
		for (int x = 0; x < w; x++) d[x] = s[x / f];
	}
}
}
#endif
