#include "log/log.h"

#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

static pthread_mutex_t g_log_lock = PTHREAD_MUTEX_INITIALIZER;
static FILE *g_log_file = NULL;
static int g_saved_stdout = -1;
static int g_saved_stderr = -1;

void fograin_log(int priority, const char *format, ...) {
    va_list arguments;
    va_start(arguments, format);
    __android_log_vprint(priority, FOGRAIN_LOG_TAG, format, arguments);
    va_end(arguments);
}

static void write_timestamp(FILE *file) {
    struct timespec now;
    if (clock_gettime(CLOCK_REALTIME, &now) != 0) {
        return;
    }
    struct tm local;
    if (localtime_r(&now.tv_sec, &local) == NULL) {
        return;
    }
    fprintf(file, "[%02d:%02d:%02d] ", local.tm_hour, local.tm_min, local.tm_sec);
}

void fograin_log_file(const char *format, ...) {
    pthread_mutex_lock(&g_log_lock);
    if (g_log_file != NULL) {
        write_timestamp(g_log_file);
        va_list arguments;
        va_start(arguments, format);
        vfprintf(g_log_file, format, arguments);
        va_end(arguments);
        fputc('\n', g_log_file);
        fflush(g_log_file);
    }
    pthread_mutex_unlock(&g_log_lock);
}

int fograin_log_redirect(const char *path) {
    pthread_mutex_lock(&g_log_lock);
    if (g_log_file != NULL) {
        pthread_mutex_unlock(&g_log_lock);
        return 0;
    }
    // 0600: the log contains account names and file paths.
    FILE *file = fopen(path, "a");
    if (file == NULL) {
        pthread_mutex_unlock(&g_log_lock);
        return -1;
    }
    setvbuf(file, NULL, _IOLBF, 0);
    g_saved_stdout = dup(STDOUT_FILENO);
    g_saved_stderr = dup(STDERR_FILENO);
    if (g_saved_stdout < 0 || g_saved_stderr < 0) {
        if (g_saved_stdout >= 0) {
            close(g_saved_stdout);
            g_saved_stdout = -1;
        }
        if (g_saved_stderr >= 0) {
            close(g_saved_stderr);
            g_saved_stderr = -1;
        }
        fclose(file);
        pthread_mutex_unlock(&g_log_lock);
        return -1;
    }
    g_log_file = file;
    dup2(fileno(file), STDOUT_FILENO);
    dup2(fileno(file), STDERR_FILENO);
    pthread_mutex_unlock(&g_log_lock);
    return 0;
}

void fograin_log_close(void) {
    pthread_mutex_lock(&g_log_lock);
    if (g_log_file == NULL) {
        pthread_mutex_unlock(&g_log_lock);
        return;
    }
    fflush(g_log_file);
    if (g_saved_stdout >= 0) {
        dup2(g_saved_stdout, STDOUT_FILENO);
        close(g_saved_stdout);
        g_saved_stdout = -1;
    }
    if (g_saved_stderr >= 0) {
        dup2(g_saved_stderr, STDERR_FILENO);
        close(g_saved_stderr);
        g_saved_stderr = -1;
    }
    fclose(g_log_file);
    g_log_file = NULL;
    pthread_mutex_unlock(&g_log_lock);
}
