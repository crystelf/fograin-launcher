// Embedded JVM launcher.
//
// Android has no executable `bin/java`; the runtime pack ships `libjvm.so` and
// usually `libjli.so`. This file calls `JLI_Launch` (preferred: it sets up the
// launcher's native paths and main-thread hooks) or falls back to
// `JNI_CreateJavaVM` when the pack has no JLI.
//
// The function is called from a dedicated Java thread with a large stack and
// returns the process exit code. It never returns to a usable UI: the `:game`
// process is torn down afterwards.
//
// The JRE preload/JAVA_HOME setup follows FCL's `jre_launcher.c` (FCL-Team/
// FoldCraftLauncher); the implementation here is independent.

#include <dlfcn.h>
#include <jni.h>
#include <limits.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "log/log.h"

typedef jint(JNICALL *CreateJavaVmFn)(JavaVM **, void **, void *);

// `JLI_Launch`'s JDK 9+ signature. JDK 8 takes fewer arguments, so the
// function is only used for a pack whose major version is known to be 9+.
typedef jint (*JliLaunchFn)(int, char **, int, const char **, int, const char **,
                            const char *, const char *, const char *,
                            const char *, jboolean, jboolean, jboolean, jint);

static char *copy_string(JNIEnv *env, jstring value) {
    if (value == NULL) {
        return NULL;
    }
    const char *chars = (*env)->GetStringUTFChars(env, value, NULL);
    if (chars == NULL) {
        return NULL;
    }
    char *copy = strdup(chars);
    (*env)->ReleaseStringUTFChars(env, value, chars);
    return copy;
}

static void free_argv(char **argv, int argc) {
    if (argv == NULL) {
        return;
    }
    for (int index = 0; index < argc; index++) {
        free(argv[index]);
    }
    free(argv);
}

/// Returns the runtime home for a `lib/.../server/libjvm.so` path.
///
/// The pack layout is `home/lib/server/libjvm.so` or
/// `home/lib/<arch>/server/libjvm.so`, so the first `/lib/` is the anchor.
/// The caller owns the returned string.
static char *java_home_from_jvm(const char *jvm_path) {
    const char *anchor = jvm_path == NULL ? NULL : strstr(jvm_path, "/lib/");
    if (anchor == NULL) {
        return NULL;
    }
    size_t length = (size_t)(anchor - jvm_path);
    char *home = malloc(length + 1);
    if (home == NULL) {
        return NULL;
    }
    memcpy(home, jvm_path, length);
    home[length] = '\0';
    return home;
}

/// Appends the pack's library directories to `LD_LIBRARY_PATH`.
///
/// `libjli.so` loads `libjvm.so` lazily; without the pack's `lib` directory on
/// the search path it falls back to exec'ing `$JAVA_HOME/bin/java`, which
/// cannot work in the game process.
static void extend_library_path(const char *java_home, const char *jvm_path,
                                const char *jli_path) {
    const char *existing = getenv("LD_LIBRARY_PATH");
    size_t needed = strlen(java_home) * 2 + 64;
    if (existing != NULL) {
        needed += strlen(existing) + 1;
    }
    if (jvm_path != NULL) {
        needed += strlen(jvm_path) + 1;
    }
    if (jli_path != NULL) {
        needed += strlen(jli_path) + 1;
    }
    char *value = calloc(needed, 1);
    if (value == NULL) {
        return;
    }
    // The JRE's `lib` and `lib/server` cover libnet/libnio/libjvm; the JLI and
    // JVM directories cover packs that keep `libjli.so` in a `jli/` subdir.
    snprintf(value, needed, "%s/lib:%s/lib/server%s%s", java_home, java_home,
             existing == NULL || existing[0] == '\0' ? "" : ":",
             existing == NULL ? "" : existing);
    setenv("LD_LIBRARY_PATH", value, 1);
    free(value);
}

/// Preloads the JRE libraries the embedded launcher needs.
///
/// FCL does the same before `JLI_Launch` (see `jre_launcher.c` and
/// `FCLauncher.setUpJavaRuntime`). Without `libjvm.so` already loaded,
/// `JLI_Launch` tries to exec the pack's `bin/java` and the app process dies.
static void preload_jre(const char *java_home, const char *jvm_path) {
    static const char *const libraries[] = {
        "libjava.so", "libnet.so", "libnio.so", "libzip.so", "libjimage.so",
        "libverify.so", "libfreetype.so", "libfontmanager.so",
        "libawt.so", "libawt_headless.so", "libjsig.so",
    };
    void *handle = dlopen(jvm_path, RTLD_NOW | RTLD_GLOBAL);
    if (handle == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "dlopen(%s) failed: %s", jvm_path,
                    dlerror());
    }
    for (size_t index = 0; index < sizeof(libraries) / sizeof(libraries[0]);
         index++) {
        char path[PATH_MAX];
        snprintf(path, sizeof(path), "%s/lib/%s", java_home, libraries[index]);
        // Optional libraries (AWT, font manager) may be absent in a headless
        // pack; log at info and keep going.
        void *library = dlopen(path, RTLD_NOW | RTLD_GLOBAL);
        if (library == NULL) {
            fograin_log(ANDROID_LOG_INFO, "optional JRE library missing: %s",
                        path);
        }
    }
}

/// Builds `java <jvmArgs> <mainClass> <gameArgs>`.
static char **build_argv(JNIEnv *env, jobjectArray jvm_args, jstring main_class,
                         jobjectArray game_args, int *argc_out) {
    jsize jvm_count = jvm_args == NULL ? 0 : (*env)->GetArrayLength(env, jvm_args);
    jsize game_count = game_args == NULL ? 0 : (*env)->GetArrayLength(env, game_args);
    int argc = 0;
    char **argv = calloc((size_t)(jvm_count + game_count + 3), sizeof(char *));
    if (argv == NULL) {
        return NULL;
    }
    // `argv[0]` is the program name; the JVM uses it for diagnostics.
    argv[argc++] = strdup("java");
    for (jsize index = 0; index < jvm_count; index++) {
        jstring argument = (jstring)(*env)->GetObjectArrayElement(env, jvm_args, index);
        argv[argc++] = copy_string(env, argument);
        (*env)->DeleteLocalRef(env, argument);
    }
    argv[argc++] = copy_string(env, main_class);
    for (jsize index = 0; index < game_count; index++) {
        jstring argument = (jstring)(*env)->GetObjectArrayElement(env, game_args, index);
        argv[argc++] = copy_string(env, argument);
        (*env)->DeleteLocalRef(env, argument);
    }
    argv[argc] = NULL;
    *argc_out = argc;
    return argv;
}

/// Applies the plan's environment (`LD_LIBRARY_PATH`, renderer variables, …).
static void apply_environment(JNIEnv *env, jobject map) {
    if (map == NULL) {
        return;
    }
    jclass map_class = (*env)->GetObjectClass(env, map);
    jmethodID entry_set =
        (*env)->GetMethodID(env, map_class, "entrySet", "()Ljava/util/Set;");
    if (entry_set == NULL) {
        return;
    }
    jobject set = (*env)->CallObjectMethod(env, map, entry_set);
    jclass set_class = (*env)->GetObjectClass(env, set);
    jmethodID iterator =
        (*env)->GetMethodID(env, set_class, "iterator", "()Ljava/util/Iterator;");
    jobject it = (*env)->CallObjectMethod(env, set, iterator);
    jclass it_class = (*env)->GetObjectClass(env, it);
    jmethodID has_next = (*env)->GetMethodID(env, it_class, "hasNext", "()Z");
    jmethodID next =
        (*env)->GetMethodID(env, it_class, "next", "()Ljava/lang/Object;");
    while ((*env)->CallBooleanMethod(env, it, has_next)) {
        jobject entry = (*env)->CallObjectMethod(env, it, next);
        jclass entry_class = (*env)->GetObjectClass(env, entry);
        jmethodID get_key =
            (*env)->GetMethodID(env, entry_class, "getKey", "()Ljava/lang/Object;");
        jmethodID get_value =
            (*env)->GetMethodID(env, entry_class, "getValue", "()Ljava/lang/Object;");
        jstring key = (jstring)(*env)->CallObjectMethod(env, entry, get_key);
        jstring value = (jstring)(*env)->CallObjectMethod(env, entry, get_value);
        char *name = copy_string(env, key);
        char *text = copy_string(env, value);
        if (name != NULL && text != NULL) {
            setenv(name, text, 1);
        }
        free(name);
        free(text);
        (*env)->DeleteLocalRef(env, key);
        (*env)->DeleteLocalRef(env, value);
        (*env)->DeleteLocalRef(env, entry);
        (*env)->DeleteLocalRef(env, entry_class);
    }
    (*env)->DeleteLocalRef(env, it);
    (*env)->DeleteLocalRef(env, it_class);
    (*env)->DeleteLocalRef(env, set);
    (*env)->DeleteLocalRef(env, set_class);
    (*env)->DeleteLocalRef(env, map_class);
}

/// Extracts the classpath from `-cp` / `-classpath` and rewrites it as a
/// system property for `JNI_CreateJavaVM`.
static char *classpath_from_argv(char **argv, int argc, int *skip_index) {
    for (int index = 1; index + 1 < argc; index++) {
        if (strcmp(argv[index], "-cp") == 0 ||
            strcmp(argv[index], "-classpath") == 0) {
            *skip_index = index;
            return argv[index + 1];
        }
    }
    *skip_index = -1;
    return NULL;
}

/// Fallback for packs without `libjli.so`: create the VM and call `main`.
static int launch_with_jni(JavaVM **jvm_out, JNIEnv **env_out, void *jvm_library,
                           char **argv, int argc, const char *main_class) {
    void *handle = dlopen(jvm_library, RTLD_NOW | RTLD_GLOBAL);
    if (handle == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "dlopen(libjvm.so) failed: %s", dlerror());
        return -1;
    }
    CreateJavaVmFn create = (CreateJavaVmFn)dlsym(handle, "JNI_CreateJavaVM");
    if (create == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "JNI_CreateJavaVM not found: %s", dlerror());
        return -1;
    }

    int classpath_index = -1;
    char *classpath = classpath_from_argv(argv, argc, &classpath_index);
    JavaVMOption *options = calloc((size_t)(argc + 1), sizeof(JavaVMOption));
    if (options == NULL) {
        return -1;
    }
    int count = 0;
    char *classpath_option = NULL;
    if (classpath != NULL) {
        size_t size = strlen(classpath) + sizeof("-Djava.class.path=");
        classpath_option = malloc(size);
        if (classpath_option == NULL) {
            free(options);
            return -1;
        }
        snprintf(classpath_option, size, "-Djava.class.path=%s", classpath);
        options[count++].optionString = classpath_option;
    }
    for (int index = 1; index < argc; index++) {
        // Everything after the main class is a game argument, not an option.
        if (index == classpath_index || index == classpath_index + 1) {
            continue;
        }
        if (strcmp(argv[index], main_class) == 0) {
            break;
        }
        options[count++].optionString = argv[index];
    }

    JavaVMInitArgs args;
    memset(&args, 0, sizeof(args));
    args.version = JNI_VERSION_1_6;
    args.nOptions = count;
    args.options = options;
    args.ignoreUnrecognized = JNI_FALSE;

    jint result = create(jvm_out, (void **)env_out, &args);
    free(classpath_option);
    free(options);
    if (result != JNI_OK || *env_out == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "JNI_CreateJavaVM failed: %d", result);
        return -1;
    }

    JNIEnv *env = *env_out;
    char *slash_class = strdup(main_class);
    if (slash_class == NULL) {
        return -1;
    }
    for (char *cursor = slash_class; *cursor != '\0'; cursor++) {
        if (*cursor == '.') {
            *cursor = '/';
        }
    }
    jclass clazz = (*env)->FindClass(env, slash_class);
    free(slash_class);
    if (clazz == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "main class not found");
        (*env)->ExceptionDescribe(env);
        return -1;
    }
    jmethodID main_method =
        (*env)->GetStaticMethodID(env, clazz, "main", "([Ljava/lang/String;)V");
    if (main_method == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "main(String[]) not found");
        return -1;
    }
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    // Everything after the main class is a game argument; the JNI fallback
    // must forward it, or Minecraft's joptsimple parser reports missing
    // required options (accessToken, version, …).
    int main_index = -1;
    for (int index = 1; index < argc; index++) {
        if (strcmp(argv[index], main_class) == 0) {
            main_index = index;
            break;
        }
    }
    int game_count = main_index < 0 ? 0 : argc - main_index - 1;
    jobjectArray arguments =
        (*env)->NewObjectArray(env, game_count, string_class, NULL);
    for (int index = 0; index < game_count; index++) {
        jstring argument = (*env)->NewStringUTF(env, argv[main_index + 1 + index]);
        (*env)->SetObjectArrayElement(env, arguments, index, argument);
        (*env)->DeleteLocalRef(env, argument);
    }
    (*env)->CallStaticVoidMethod(env, clazz, main_method, arguments);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        return -1;
    }
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_fograin_launcher_runtime_VMLauncher_launch(
    JNIEnv *env, jclass clazz, jstring jvm_library, jstring jli_library,
    jstring working_directory, jstring log_file, jobjectArray jvm_args,
    jstring main_class, jobjectArray game_args, jobject environment) {
    (void)clazz;
    char *jvm_path = copy_string(env, jvm_library);
    char *jli_path = copy_string(env, jli_library);
    char *directory = copy_string(env, working_directory);
    char *log_path = copy_string(env, log_file);
    char *main = copy_string(env, main_class);
    if (jvm_path == NULL || main == NULL) {
        free(jvm_path);
        free(jli_path);
        free(directory);
        free(log_path);
        free(main);
        return -1;
    }

    if (log_path != NULL) {
        if (fograin_log_redirect(log_path) != 0) {
            fograin_log(ANDROID_LOG_WARN, "cannot open %s; logging to logcat",
                        log_path);
        }
    }
    if (directory != NULL && chdir(directory) != 0) {
        fograin_log(ANDROID_LOG_WARN, "chdir(%s) failed", directory);
    }
    apply_environment(env, environment);

    int argc = 0;
    char **argv = build_argv(env, jvm_args, main_class, game_args, &argc);
    if (argv == NULL) {
        fograin_log(ANDROID_LOG_ERROR, "cannot allocate the JVM argv");
        free(jvm_path);
        free(jli_path);
        free(directory);
        free(log_path);
        free(main);
        return -1;
    }

    int exit_code = -1;
    char *java_home = java_home_from_jvm(jvm_path);
    if (java_home != NULL) {
        // The pack's `libjli`/`libjvm` expect `JAVA_HOME`, the sibling
        // libraries already loaded and the pack's `lib` directory on the
        // search path. FCL's `jre_launcher.c` preloads the same set before
        // calling `JLI_Launch`.
        setenv("JAVA_HOME", java_home, 1);
        extend_library_path(java_home, jvm_path, jli_path);
        preload_jre(java_home, jvm_path);
    }

    void *jli_handle = NULL;
    // The Android runtime packs FCL ships are patched to exec `bin/java` from
    // `JAVA_HOME` when `JLI_Launch` cannot find a preloaded JVM. App-private
    // files are not executable under SELinux, so the default is the
    // `JNI_CreateJavaVM` path. Set `FOGRAIN_USE_JLI=1` for packs that are known
    // to run fully in-process.
    const char *use_jli = getenv("FOGRAIN_USE_JLI");
    if (jli_path != NULL && use_jli != NULL && strcmp(use_jli, "1") == 0) {
        jli_handle = dlopen(jli_path, RTLD_NOW | RTLD_GLOBAL);
        if (jli_handle == NULL) {
            fograin_log(ANDROID_LOG_WARN, "dlopen(%s) failed: %s", jli_path,
                        dlerror());
        }
    }
    if (jli_handle != NULL) {
        JliLaunchFn launch = (JliLaunchFn)dlsym(jli_handle, "JLI_Launch");
        if (launch != NULL) {
            fograin_log(ANDROID_LOG_INFO, "JLI_Launch with %d arguments", argc);
            exit_code = launch(argc, argv, 0, NULL, 0, NULL, NULL, NULL, "java",
                               "java", JNI_FALSE, JNI_FALSE, JNI_FALSE, 0);
            fograin_log(ANDROID_LOG_INFO, "JLI_Launch returned %d", exit_code);
            free(java_home);
            free_argv(argv, argc);
            free(jvm_path);
            free(jli_path);
            free(directory);
            free(log_path);
            free(main);
            return exit_code;
        }
        fograin_log(ANDROID_LOG_WARN, "JLI_Launch not exported; using JNI");
    }

    JavaVM *vm = NULL;
    JNIEnv *vm_env = NULL;
    exit_code = launch_with_jni(&vm, &vm_env, jvm_path, argv, argc, main);
    free(java_home);
    free_argv(argv, argc);
    free(jvm_path);
    free(jli_path);
    free(directory);
    free(log_path);
    free(main);
    return exit_code;
}
