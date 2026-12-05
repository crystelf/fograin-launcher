// Minimal `java`-compatible launcher for Android installer/processor jars.
//
// Android runtime packs have no `bin/java`; this PIE executable creates the
// JVM from the pack's `libjvm.so` and runs a main class with a `-cp` path. It
// implements the subset Forge/NeoForge processors and the OptiFine patcher
// use: `-cp`/`-classpath`, `-D...`, `-X...`, `--add-opens`, `-ea`, a main
// class and its arguments.
//
// The binary is packaged as `libfograin_java.so` so Gradle extracts it into
// `nativeLibraryDir`, the one app-owned directory Android still allows
// executing from.

#include <android/api-level.h>
#include <dlfcn.h>
#include <jni.h>
#include <malloc.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef jint(JNICALL *CreateJavaVmFn)(JavaVM **, void **, void *);

static char *join_path(const char *base, const char *suffix) {
    size_t length = strlen(base) + strlen(suffix) + 2;
    char *path = malloc(length);
    if (path != NULL) {
        snprintf(path, length, "%s/%s", base, suffix);
    }
    return path;
}

static void extend_library_path(const char *java_home) {
    const char *existing = getenv("LD_LIBRARY_PATH");
    size_t needed = strlen(java_home) * 2 + 64;
    if (existing != NULL) {
        needed += strlen(existing) + 1;
    }
    char *value = calloc(needed, 1);
    if (value == NULL) {
        return;
    }
    snprintf(value, needed, "%s/lib:%s/lib/server%s%s", java_home, java_home,
             existing == NULL || existing[0] == '\0' ? "" : ":",
             existing == NULL ? "" : existing);
    setenv("LD_LIBRARY_PATH", value, 1);
    free(value);
}

static void preload(const char *java_home, const char *jvm_path) {
    // `libnet.so`/`libjava.so` have `libjvm.so` as a DT_NEEDED entry; load it
    // first or every subsequent preload fails with "library libjvm.so not
    // found" in the default linker namespace.
    dlopen(jvm_path, RTLD_NOW | RTLD_GLOBAL);
    static const char *const libraries[] = {
        "libjava.so", "libnet.so", "libnio.so", "libzip.so", "libjimage.so",
        "libverify.so", "libjli.so", "libjsig.so",
    };
    for (size_t index = 0; index < sizeof(libraries) / sizeof(libraries[0]);
         index++) {
        char *path = join_path(java_home, libraries[index]);
        if (path == NULL) {
            continue;
        }
        // The library lives under `lib/`, not `lib/server/`.
        char full[PATH_MAX];
        snprintf(full, sizeof(full), "%s/lib/%s", java_home, libraries[index]);
        dlopen(full, RTLD_NOW | RTLD_GLOBAL);
        free(path);
    }
}

static void usage(void) {
    fprintf(stderr,
            "fograin_java: usage: fograin_java [-cp classpath] [-Dk=v] [-Xmx..] "
            "mainClass [args...]\n");
}

int main(int argc, char **argv) {
    // The embedded OpenJDK predates Android's tagged heap pointers. The game
    // process disables tagging in the manifest; installer processors run in a
    // separate `fograin_java` process, so disable it here before the VM starts.
    if (android_get_device_api_level() >= 31) {
        mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, M_HEAP_TAGGING_LEVEL_NONE);
    }
    const char *java_home = getenv("FOGRAIN_JAVA_HOME");
    if (java_home == NULL || java_home[0] == '\0') {
        java_home = getenv("JAVA_HOME");
    }
    if (java_home == NULL || java_home[0] == '\0') {
        fprintf(stderr, "fograin_java: JAVA_HOME is not set\n");
        return 2;
    }
    setenv("JAVA_HOME", java_home, 1);

    char jvm_path[PATH_MAX];
    snprintf(jvm_path, sizeof(jvm_path), "%s/lib/server/libjvm.so", java_home);
    if (access(jvm_path, R_OK) != 0) {
        snprintf(jvm_path, sizeof(jvm_path), "%s/lib/%s/server/libjvm.so",
                 java_home, "aarch64");
    }

    const char *classpath = NULL;
    const char *main_class = NULL;
    int main_index = -1;
    for (int index = 1; index < argc; index++) {
        const char *arg = argv[index];
        if (strcmp(arg, "-cp") == 0 || strcmp(arg, "-classpath") == 0) {
            if (index + 1 >= argc) {
                usage();
                return 2;
            }
            classpath = argv[++index];
        } else if (strcmp(arg, "-jar") == 0) {
            fprintf(stderr, "fograin_java: -jar is not supported; use -cp\n");
            return 2;
        } else if (strcmp(arg, "-version") == 0 || strcmp(arg, "--version") == 0) {
            printf("fograin_java (Android OpenJDK)\n");
            return 0;
        } else if (arg[0] == '-' && arg[1] != '\0') {
            // JVM options (`-D`, `-X`, `--add-opens`, `-ea`, ...) are passed
            // through to JNI_CreateJavaVM.
            continue;
        } else {
            main_class = arg;
            main_index = index;
            break;
        }
    }
    if (main_class == NULL || main_index < 0) {
        usage();
        return 2;
    }

    extend_library_path(java_home);
    preload(java_home, jvm_path);

    void *handle = dlopen(jvm_path, RTLD_NOW | RTLD_GLOBAL);
    if (handle == NULL) {
        fprintf(stderr, "fograin_java: dlopen(%s) failed: %s\n", jvm_path,
                dlerror());
        return 1;
    }
    CreateJavaVmFn create = (CreateJavaVmFn)dlsym(handle, "JNI_CreateJavaVM");
    if (create == NULL) {
        fprintf(stderr, "fograin_java: JNI_CreateJavaVM missing: %s\n",
                dlerror());
        return 1;
    }

    JavaVMOption *options = calloc((size_t)argc + 4, sizeof(JavaVMOption));
    if (options == NULL) {
        return 1;
    }
    int count = 0;
    char *classpath_option = NULL;
    char java_home_option[PATH_MAX];
    snprintf(java_home_option, sizeof(java_home_option), "-Djava.home=%s",
             java_home);
    options[count++].optionString = java_home_option;
    options[count++].optionString = "-Djava.awt.headless=true";
    const char *tmp = getenv("TMPDIR");
    char tmp_option[PATH_MAX];
    if (tmp != NULL && tmp[0] != '\0') {
        snprintf(tmp_option, sizeof(tmp_option), "-Djava.io.tmpdir=%s", tmp);
        options[count++].optionString = tmp_option;
    }
    if (classpath != NULL) {
        size_t size = strlen(classpath) + sizeof("-Djava.class.path=");
        classpath_option = malloc(size);
        if (classpath_option == NULL) {
            free(options);
            return 1;
        }
        snprintf(classpath_option, size, "-Djava.class.path=%s", classpath);
        options[count++].optionString = classpath_option;
    }
    for (int index = 1; index < main_index; index++) {
        const char *arg = argv[index];
        if (strcmp(arg, "-cp") == 0 || strcmp(arg, "-classpath") == 0) {
            index++;
            continue;
        }
        options[count++].optionString = (char *)arg;
    }

    JavaVM *vm = NULL;
    JNIEnv *env = NULL;
    JavaVMInitArgs vm_args;
    memset(&vm_args, 0, sizeof(vm_args));
    vm_args.version = JNI_VERSION_1_6;
    vm_args.nOptions = count;
    vm_args.options = options;
    vm_args.ignoreUnrecognized = JNI_FALSE;
    jint result = create(&vm, (void **)&env, &vm_args);
    free(classpath_option);
    free(options);
    if (result != JNI_OK || env == NULL) {
        fprintf(stderr, "fograin_java: JNI_CreateJavaVM failed: %d\n", result);
        return 1;
    }

    char *slash = strdup(main_class);
    if (slash == NULL) {
        return 1;
    }
    for (char *cursor = slash; *cursor != '\0'; cursor++) {
        if (*cursor == '.') {
            *cursor = '/';
        }
    }
    jclass clazz = (*env)->FindClass(env, slash);
    free(slash);
    if (clazz == NULL) {
        (*env)->ExceptionDescribe(env);
        return 1;
    }
    jmethodID main_method =
        (*env)->GetStaticMethodID(env, clazz, "main", "([Ljava/lang/String;)V");
    if (main_method == NULL) {
        (*env)->ExceptionDescribe(env);
        return 1;
    }
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    int argument_count = argc - main_index - 1;
    jobjectArray arguments =
        (*env)->NewObjectArray(env, argument_count, string_class, NULL);
    for (int index = 0; index < argument_count; index++) {
        jstring value = (*env)->NewStringUTF(env, argv[main_index + 1 + index]);
        (*env)->SetObjectArrayElement(env, arguments, index, value);
        (*env)->DeleteLocalRef(env, value);
    }
    (*env)->CallStaticVoidMethod(env, clazz, main_method, arguments);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
        fflush(NULL);
        _exit(1);
    }
    // `DestroyJavaVM` waits for every non-daemon thread. Installer tools can
    // leave a pool thread behind, which made the Rust install graph wait
    // forever; this process exists to run one main class, so exit directly.
    fflush(NULL);
    _exit(0);
}
