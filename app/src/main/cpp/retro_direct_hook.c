#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <string.h>
#include <unistd.h>

#if defined(__aarch64__)
#include <elf.h>
#include <link.h>
#include <sys/mman.h>
#endif

#define HOOK_TAG "RetroDirectHook"
#define HOOK_LOGI(...) __android_log_print(ANDROID_LOG_INFO, HOOK_TAG, __VA_ARGS__)
#define HOOK_LOGW(...) __android_log_print(ANDROID_LOG_WARN, HOOK_TAG, __VA_ARGS__)
#define HOOK_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, HOOK_TAG, __VA_ARGS__)

static atomic_int g_force_direct_tid = ATOMIC_VAR_INIT(0);
static atomic_int g_last_hook_applied = ATOMIC_VAR_INIT(0);

#if defined(__aarch64__)

static pthread_mutex_t g_hook_mutex = PTHREAD_MUTEX_INITIALIZER;
static atomic_int g_hook_installed = ATOMIC_VAR_INIT(0);
static _Atomic(void *) g_orig_audiotrack_set = ATOMIC_VAR_INIT(NULL);

#define RETRO_AUDIO_OUTPUT_FLAG_DIRECT    0x1u
#define RETRO_AUDIO_OUTPUT_FLAG_HW_AV_SYNC 0x40u

__attribute__((visibility("hidden"), used))
uint64_t retro_intercept_direct_flags(uint32_t flags, uint32_t sample_rate, uint32_t format) {
    int target_tid = atomic_load_explicit(&g_force_direct_tid, memory_order_acquire);
    if (target_tid != 0 && target_tid == (int)gettid()) {
        uint32_t new_flags = (flags & ~RETRO_AUDIO_OUTPUT_FLAG_HW_AV_SYNC) | RETRO_AUDIO_OUTPUT_FLAG_DIRECT;
        atomic_store_explicit(&g_last_hook_applied, 1, memory_order_release);
        HOOK_LOGI("Intercepted AudioTrack::set tid=%d (sr=%uHz fmt=0x%x): flags 0x%x -> 0x%x",
                  target_tid, sample_rate, format, flags, new_flags);
        return (uint64_t)new_flags;
    }
    return (uint64_t)flags;
}

__attribute__((visibility("hidden"), used))
void *retro_get_orig_audiotrack_set(void) {
    return atomic_load_explicit(&g_orig_audiotrack_set, memory_order_acquire);
}

extern void retro_audiotrack_set_trampoline(void);

__asm__(
    ".text\n"
    ".align 4\n"
    ".global retro_audiotrack_set_trampoline\n"
    ".type retro_audiotrack_set_trampoline, %function\n"
    "retro_audiotrack_set_trampoline:\n"
    "    sub sp, sp, #160\n"
    "    stp x29, x30, [sp, #0]\n"
    "    stp x0, x1,   [sp, #16]\n"
    "    stp x2, x3,   [sp, #32]\n"
    "    stp x4, x5,   [sp, #48]\n"
    "    stp x6, x7,   [sp, #64]\n"
    "    str x8,       [sp, #80]\n"
    "    stp q0, q1,   [sp, #96]\n"
    "    stp q2, q3,   [sp, #128]\n"
    "    mov x29, sp\n"
    "    mov w0, w6\n"
    "    mov w1, w2\n"
    "    mov w2, w3\n"
    "    bl retro_intercept_direct_flags\n"
    "    str x0,       [sp, #64]\n"
    "    bl retro_get_orig_audiotrack_set\n"
    "    mov x17, x0\n"
    "    ldp q2, q3,   [sp, #128]\n"
    "    ldp q0, q1,   [sp, #96]\n"
    "    ldr x8,       [sp, #80]\n"
    "    ldp x6, x7,   [sp, #64]\n"
    "    ldp x4, x5,   [sp, #48]\n"
    "    ldp x2, x3,   [sp, #32]\n"
    "    ldp x0, x1,   [sp, #16]\n"
    "    ldp x29, x30, [sp, #0]\n"
    "    add sp, sp, #160\n"
    "    br x17\n"
);

typedef struct {
    void **got_slot;
    uintptr_t load_bias;
} PhdrSearchContext;

static uintptr_t resolve_dyn_ptr(uintptr_t raw_val, uintptr_t load_bias) {
    if (raw_val == 0) return 0;
    return (raw_val < load_bias) ? (load_bias + raw_val) : raw_val;
}

static void **search_rela_table(
        const Elf64_Rela *rela, size_t rela_count,
        const Elf64_Sym *symtab, const char *strtab, uintptr_t load_bias) {
    if (!rela || !symtab || !strtab) return NULL;
    for (size_t i = 0; i < rela_count; i++) {
        size_t sym_idx = ELF64_R_SYM(rela[i].r_info);
        if (sym_idx == 0) continue;
        const char *sym_name = strtab + symtab[sym_idx].st_name;
        if (sym_name && strncmp(sym_name, "_ZN7android10AudioTrack3setE", 28) == 0) {
            uintptr_t slot_addr = load_bias + (uintptr_t)rela[i].r_offset;
            HOOK_LOGI("Located %s GOT slot=%p", sym_name, (void *)slot_addr);
            return (void **)slot_addr;
        }
    }
    return NULL;
}

static int phdr_callback(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    if (!info || !info->dlpi_name || !strstr(info->dlpi_name, "libandroid_runtime.so")) {
        return 0;
    }

    PhdrSearchContext *ctx = (PhdrSearchContext *)data;
    ctx->load_bias = (uintptr_t)info->dlpi_addr;

    const Elf64_Dyn *dyn = NULL;
    for (int i = 0; i < (int)info->dlpi_phnum; i++) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dyn = (const Elf64_Dyn *)(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (!dyn) {
        HOOK_LOGW("libandroid_runtime.so missing PT_DYNAMIC");
        return 1;
    }

    const Elf64_Rela *jmprel = NULL;
    size_t pltrelsz = 0;
    const Elf64_Rela *reladyn = NULL;
    size_t relasz = 0;
    const Elf64_Sym *symtab = NULL;
    const char *strtab = NULL;

    for (const Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_JMPREL:
                jmprel = (const Elf64_Rela *)resolve_dyn_ptr((uintptr_t)d->d_un.d_ptr, ctx->load_bias);
                break;
            case DT_PLTRELSZ:
                pltrelsz = (size_t)d->d_un.d_val;
                break;
            case DT_RELA:
                reladyn = (const Elf64_Rela *)resolve_dyn_ptr((uintptr_t)d->d_un.d_ptr, ctx->load_bias);
                break;
            case DT_RELASZ:
                relasz = (size_t)d->d_un.d_val;
                break;
            case DT_SYMTAB:
                symtab = (const Elf64_Sym *)resolve_dyn_ptr((uintptr_t)d->d_un.d_ptr, ctx->load_bias);
                break;
            case DT_STRTAB:
                strtab = (const char *)resolve_dyn_ptr((uintptr_t)d->d_un.d_ptr, ctx->load_bias);
                break;
            default:
                break;
        }
    }

    if (jmprel && pltrelsz > 0) {
        ctx->got_slot = search_rela_table(
                jmprel, pltrelsz / sizeof(Elf64_Rela), symtab, strtab, ctx->load_bias);
    }
    if (!ctx->got_slot && reladyn && relasz > 0) {
        ctx->got_slot = search_rela_table(
                reladyn, relasz / sizeof(Elf64_Rela), symtab, strtab, ctx->load_bias);
    }
    return 1;
}

static int install_got_hook_locked(void) {
    if (atomic_load_explicit(&g_hook_installed, memory_order_acquire)) {
        return 1;
    }

    PhdrSearchContext ctx;
    memset(&ctx, 0, sizeof(ctx));
    dl_iterate_phdr(phdr_callback, &ctx);

    void **slot = ctx.got_slot;
    if (!slot) {
        HOOK_LOGE("Failed to locate libandroid_runtime AudioTrack::set GOT slot");
        return 0;
    }

    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) page_size = 4096;
    uintptr_t slot_addr = (uintptr_t)slot;
    uintptr_t page_start = slot_addr & ~((uintptr_t)page_size - 1u);

    if (mprotect((void *)page_start, (size_t)page_size, PROT_READ | PROT_WRITE) != 0) {
        HOOK_LOGE("mprotect(PROT_READ|PROT_WRITE) failed page=%p", (void *)page_start);
        return 0;
    }

    void *tramp = (void *)&retro_audiotrack_set_trampoline;
    void *cur = *slot;
    if (cur == tramp) {
        atomic_store_explicit(&g_hook_installed, 1, memory_order_release);
        return 1;
    }

    atomic_store_explicit(&g_orig_audiotrack_set, cur, memory_order_release);
    atomic_store_explicit((_Atomic(void *) *)slot, tramp, memory_order_release);
    atomic_store_explicit(&g_hook_installed, 1, memory_order_release);

    HOOK_LOGI("Installed AudioTrack::set GOT hook at %p (orig=%p)", (void *)slot, cur);
    return 1;
}

#endif /* defined(__aarch64__) */

JNIEXPORT jboolean JNICALL
Java_com_retrocorner_player_SurfansDirectHook_nativeInstallDirectHook(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
#if defined(__aarch64__)
    pthread_mutex_lock(&g_hook_mutex);
    int ok = install_got_hook_locked();
    pthread_mutex_unlock(&g_hook_mutex);
    return ok ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_SurfansDirectHook_nativeSetForceDirectForCurrentThread(
        JNIEnv *env, jclass cls, jboolean enable) {
    (void)env; (void)cls;
    if (enable) {
        atomic_store_explicit(&g_last_hook_applied, 0, memory_order_release);
        atomic_store_explicit(&g_force_direct_tid, (int)gettid(), memory_order_release);
    } else {
        atomic_store_explicit(&g_force_direct_tid, 0, memory_order_release);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_retrocorner_player_SurfansDirectHook_nativeConsumeHookAppliedFlag(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return atomic_exchange_explicit(&g_last_hook_applied, 0, memory_order_acq_rel) ? JNI_TRUE : JNI_FALSE;
}
