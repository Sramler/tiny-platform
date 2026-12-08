#include <dlfcn.h>
#include <jni.h>
#include <mach/mach_time.h>
#include <stdint.h>

/* XNU resource_private.h: THSC_TIME_CPI_PER_PERF_LEVEL and thsc_time_cpi. */
enum { TIME_CPI_PER_PERF_LEVEL = 4, PERFORMANCE_LEVELS = 2 };
struct level_counts {
    uint64_t instructions;
    uint64_t cycles;
    uint64_t user_time;
    uint64_t system_time;
};

JNIEXPORT void JNICALL Java_FesodMatchedBenchmark_snapshot(JNIEnv *env, jclass unused, jlongArray output) {
    (void)unused;
    static int (*thread_selfcounts)(uint32_t, void *, size_t);
    if (!thread_selfcounts) {
        thread_selfcounts = dlsym(RTLD_DEFAULT, "thread_selfcounts");
    }
    struct level_counts levels[PERFORMANCE_LEVELS] = {0};
    mach_timebase_info_data_t timebase;
    if (!thread_selfcounts
            || thread_selfcounts(TIME_CPI_PER_PERF_LEVEL, levels, sizeof(levels))
            || mach_timebase_info(&timebase) != KERN_SUCCESS) {
        (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"),
                "macOS did not expose per-thread performance-level counters");
        return;
    }
    jlong data[PERFORMANCE_LEVELS * 3];
    for (int i = 0; i < PERFORMANCE_LEVELS; i++) {
        struct level_counts count = levels[i];
        data[i * 3] = (jlong)((__uint128_t)(count.user_time + count.system_time)
                * timebase.numer / timebase.denom);
        data[i * 3 + 1] = (jlong)count.instructions;
        data[i * 3 + 2] = (jlong)count.cycles;
    }
    (*env)->SetLongArrayRegion(env, output, 0, PERFORMANCE_LEVELS * 3, data);
}
