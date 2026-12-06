/* Linked into libarm64ecfex.dll by tools/fex/lto-full.cmake and compiled without LTO: FEX's own
 * FlushInstructionCache and GetCurrentProcess (Common/WinAPI) are called only by compiler-rt's __clear_cache, which joins the
 * link after LTO, so full LTO would drop them without a reference from a regular object. See lto-keep-wow64.c. */
extern int FlushInstructionCache(void);
extern void *GetCurrentProcess(void);

__attribute__((used)) static void *const gn_lto_keep_arm64ec[] = {
    (void *)FlushInstructionCache,
    (void *)GetCurrentProcess,
};
