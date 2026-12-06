/* Linked into libwow64fex.dll by tools/fex/lto-full.cmake and compiled without LTO, so the linker sees these
 * references from a regular object before it runs full LTO: BTCpuSimulateImpl is otherwise called only from
 * inline assembly, and FEX's FlushInstructionCache and GetCurrentProcess only by
 * compiler-rt's __clear_cache, which joins the link after
 * LTO. Without a regular-object reference, full LTO drops both definitions (thin LTO kept them). */
extern void BTCpuSimulateImpl(void);
extern int FlushInstructionCache(void);
extern void *GetCurrentProcess(void);

__attribute__((used)) static void *const gn_lto_keep_wow64[] = {
    (void *)BTCpuSimulateImpl,
    (void *)FlushInstructionCache,
    (void *)GetCurrentProcess,
};
