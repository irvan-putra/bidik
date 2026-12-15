/* Minimal config.h for the Android build of rnnoise.
 *
 * Upstream generates this with autotools. The sources only need to know
 * that stdint.h exists; every other option (NEON, SSE, runtime CPU
 * detection) defaults to off, which is the portable C path.
 */
#define HAVE_STDINT_H 1
#define HAVE_LRINTF 1
