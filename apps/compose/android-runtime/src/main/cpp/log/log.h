// Minimal logging shim shared by the runtime bridges.
//
// JLI writes the game's whole log to `stdout`; the launcher needs it in
// `logs/latest.log` with timestamps *and* in logcat while debugging. The
// functions here are the only place that knows about both sinks.

#ifndef FOGRAIN_RUNTIME_LOG_LOG_H
#define FOGRAIN_RUNTIME_LOG_LOG_H

#include <android/log.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FOGRAIN_LOG_TAG "FograinRuntime"

/// Logs one formatted line to logcat at `priority`.
void fograin_log(int priority, const char *format, ...)
    __attribute__((format(printf, 2, 3)));

/// Redirects `stdout` and `stderr` into `path` (append, line-buffered).
///
/// Returns 0 on success and -1 when the file cannot be opened; the JVM still
/// starts in that case and only the file sink is missing. The previous
/// descriptors are restored by [fograin_log_close].
int fograin_log_redirect(const char *path);

/// Restores the original `stdout`/`stderr` and closes the log file.
void fograin_log_close(void);

/// Appends a line to the redirected log file, if it is open.
void fograin_log_file(const char *format, ...)
    __attribute__((format(printf, 1, 2)));

#ifdef __cplusplus
}
#endif

#endif  // FOGRAIN_RUNTIME_LOG_LOG_H
