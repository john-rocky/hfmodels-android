// Runs Dexter's three graphs on the GPU through the LiteRT C API, the way the model page's replay.cc does.
// libLiteRt.so is opened at run time; the few C declarations it needs are written out here.
#include <dlfcn.h>
#include <jni.h>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace {
using Status = int;
using H = void*;
using Index = size_t;
constexpr int kGpu = 1 << 1;
constexpr int kLockRead = 0, kLockWrite = 1;

struct Api {
  Status (*CreateEnvironment)(int, const void*, H*);
  void (*DestroyEnvironment)(H);
  Status (*CreateModelFromFile)(H, const char*, H*);
  void (*DestroyModel)(H);
  Status (*GetModelSignature)(H, Index, H*);
  Status (*GetNumSignatureInputs)(H, Index*);
  Status (*GetNumSignatureOutputs)(H, Index*);
  Status (*CreateOptions)(H*);
  void (*DestroyOptions)(H);
  Status (*SetOptionsHardwareAccelerators)(H, int);
  Status (*CreateOpaqueOptions)(const char*, void*, void (*)(void*), H*);
  Status (*AddOpaqueOptions)(H, H);
  Status (*CreateCompiledModel)(H, H, H, H*);
  void (*DestroyCompiledModel)(H);
  Status (*CompiledModelIsNonCpuFullyAccelerated)(H, bool*);
  Status (*GetSignatureInputTensorByIndex)(H, Index, H*);
  Status (*GetSignatureOutputTensorByIndex)(H, Index, H*);
  Status (*GetCompiledModelInputBufferRequirements)(H, Index, Index, H*);
  Status (*GetCompiledModelOutputBufferRequirements)(H, Index, Index, H*);
  Status (*GetRankedTensorType)(H, void*);
  Status (*CreateManagedTensorBufferFromRequirements)(H, const void*, H, H*);
  Status (*GetTensorBufferPackedSize)(H, size_t*);
  Status (*LockTensorBuffer)(H, void**, int);
  Status (*UnlockTensorBuffer)(H);
  void (*DestroyTensorBuffer)(H);
  Status (*RunCompiledModel)(H, Index, size_t, H*, size_t, H*);
} api;

std::string error;

#define CHECK(expr)                                                       \
  do {                                                                    \
    Status s_ = (expr);                                                   \
    if (s_ != 0) throw std::string(#expr) + " failed (" + std::to_string(s_) + ")"; \
  } while (0)

bool load_api() {
  void* lib = dlopen("libLiteRt.so", RTLD_NOW | RTLD_GLOBAL);
  if (!lib) { error = std::string("cannot open libLiteRt.so: ") + dlerror(); return false; }
#define SYM(name)                                                          \
  api.name = reinterpret_cast<decltype(api.name)>(dlsym(lib, "LiteRt" #name)); \
  if (!api.name) { error = "missing LiteRt" #name; return false; }
  SYM(CreateEnvironment) SYM(DestroyEnvironment) SYM(CreateModelFromFile) SYM(DestroyModel)
  SYM(GetModelSignature) SYM(GetNumSignatureInputs) SYM(GetNumSignatureOutputs) SYM(CreateOptions)
  SYM(DestroyOptions) SYM(SetOptionsHardwareAccelerators) SYM(CreateOpaqueOptions) SYM(AddOpaqueOptions)
  SYM(CreateCompiledModel) SYM(DestroyCompiledModel) SYM(CompiledModelIsNonCpuFullyAccelerated)
  SYM(GetSignatureInputTensorByIndex) SYM(GetSignatureOutputTensorByIndex)
  SYM(GetCompiledModelInputBufferRequirements) SYM(GetCompiledModelOutputBufferRequirements)
  SYM(GetRankedTensorType) SYM(CreateManagedTensorBufferFromRequirements) SYM(GetTensorBufferPackedSize)
  SYM(LockTensorBuffer) SYM(UnlockTensorBuffer) SYM(DestroyTensorBuffer) SYM(RunCompiledModel)
#undef SYM
  return true;
}

struct Graph {
  H model = nullptr, cm = nullptr, opts = nullptr;
  size_t n = 0, m = 0, base;
  std::vector<H> buf;
  std::vector<size_t> sz;  // floats
  std::vector<float> out;

  Graph(H env, const std::string& path, size_t expected) : base(expected) {
    H sig;
    CHECK(api.CreateModelFromFile(env, path.c_str(), &model));
    CHECK(api.GetModelSignature(model, 0, &sig));
    CHECK(api.GetNumSignatureInputs(sig, &n));
    CHECK(api.GetNumSignatureOutputs(sig, &m));
    if (n != base + (base == 4 ? 36 : 0) || m != 1 + (n - base)) throw std::string("unexpected graph contract: ") + path;
    buf.assign(n + m, nullptr);
    sz.assign(n + m, 0);
    CHECK(api.CreateOptions(&opts));
    CHECK(api.SetOptionsHardwareAccelerators(opts, kGpu));
    std::string payload = "precision = 2\n";
    if (n > base)
      payload +=
          "external_tensors_mode = false\n"
          "external_tensor_patterns = [\"kv_cache_\"]\n"
          "buffer_storage_tensor_patterns = [\"kv_cache_c_\", \"kv_cache_r_\"]\n";
    H opaque;
    CHECK(api.CreateOpaqueOptions("gpu_options", strdup(payload.c_str()), free, &opaque));
    CHECK(api.AddOpaqueOptions(opts, opaque));
    CHECK(api.CreateCompiledModel(env, model, opts, &cm));
    bool full = false;
    CHECK(api.CompiledModelIsNonCpuFullyAccelerated(cm, &full));
    if (!full) throw std::string("the GPU could not take the whole graph: ") + path;
    alignas(16) unsigned char type[256];
    for (size_t i = 0; i < n + m; ++i) {
      H tensor, req;
      if (i < n) {
        CHECK(api.GetSignatureInputTensorByIndex(sig, i, &tensor));
        CHECK(api.GetCompiledModelInputBufferRequirements(cm, 0, i, &req));
      } else {
        CHECK(api.GetSignatureOutputTensorByIndex(sig, i - n, &tensor));
        CHECK(api.GetCompiledModelOutputBufferRequirements(cm, 0, i - n, &req));
      }
      memset(type, 0, sizeof type);
      CHECK(api.GetRankedTensorType(tensor, type));
      CHECK(api.CreateManagedTensorBufferFromRequirements(env, type, req, &buf[i]));
      size_t bytes;
      CHECK(api.GetTensorBufferPackedSize(buf[i], &bytes));
      if (bytes % 4) throw std::string("buffer size");
      sz[i] = bytes / 4;
    }
    out.resize(sz[n]);
  }
  void write(size_t i, const float* data, size_t count) {
    if (count != sz[i]) throw std::string("input length mismatch");
    void* p;
    CHECK(api.LockTensorBuffer(buf[i], &p, kLockWrite));
    memcpy(p, data, count * 4);
    CHECK(api.UnlockTensorBuffer(buf[i]));
  }
  void zero(size_t i) {
    void* p;
    CHECK(api.LockTensorBuffer(buf[i], &p, kLockWrite));
    memset(p, 0, sz[i] * 4);
    CHECK(api.UnlockTensorBuffer(buf[i]));
  }
  void run() {
    // Both ML Drift kernels use output 1 as their own initial state, so the state buffers start at zero.
    for (size_t i = base; i < n; ++i) zero(i);
    for (size_t i = n + 1; i < n + m; ++i) zero(i);
    CHECK(api.RunCompiledModel(cm, 0, n, buf.data(), m, buf.data() + n));
    void* p;
    CHECK(api.LockTensorBuffer(buf[n], &p, kLockRead));
    memcpy(out.data(), p, sz[n] * 4);
    CHECK(api.UnlockTensorBuffer(buf[n]));
  }
  ~Graph() {
    for (H b : buf)
      if (b) api.DestroyTensorBuffer(b);
    if (cm) api.DestroyCompiledModel(cm);
    if (opts) api.DestroyOptions(opts);
    if (model) api.DestroyModel(model);
  }
};

struct Session {
  H env = nullptr;
  Graph *frame = nullptr, *fovea = nullptr, *backbone = nullptr;
  ~Session() {
    delete backbone;
    delete fovea;
    delete frame;
    if (env) api.DestroyEnvironment(env);
  }
};

std::vector<float> floats(JNIEnv* e, jfloatArray a) {
  std::vector<float> v(e->GetArrayLength(a));
  e->GetFloatArrayRegion(a, 0, v.size(), v.data());
  return v;
}
void fail(JNIEnv* e, const std::string& message) {
  e->ThrowNew(e->FindClass("java/lang/IllegalStateException"), message.c_str());
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_johnrocky_hfmodels_samples_dexter_Native_open(JNIEnv* e, jclass, jstring dir) {
  static bool ready = load_api();
  if (!ready) { fail(e, error); return 0; }
  const char* d = e->GetStringUTFChars(dir, nullptr);
  std::string folder = d;
  e->ReleaseStringUTFChars(dir, d);
  Session* s = new Session();
  try {
    CHECK(api.CreateEnvironment(0, nullptr, &s->env));
    s->frame = new Graph(s->env, folder + "/vision_frame.tflite", 1);
    s->fovea = new Graph(s->env, folder + "/vision_fovea.tflite", 1);
    s->backbone = new Graph(s->env, folder + "/backbone.tflite", 4);
    if (s->frame->out.size() != 480 * 1024 || s->fovea->out.size() != 441 * 1024 || s->backbone->sz[0] != 1139 * 1024)
      throw std::string("unexpected graph dimensions");
  } catch (const std::string& m) {
    delete s;
    fail(e, m);
    return 0;
  }
  return reinterpret_cast<jlong>(s);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_io_github_johnrocky_hfmodels_samples_dexter_Native_run(JNIEnv* e, jclass, jlong handle, jfloatArray frame,
                                                            jfloatArray fovea, jfloatArray embeds, jfloatArray cos,
                                                            jfloatArray sin, jfloatArray valid, jint frameAt,
                                                            jint foveaAt) {
  Session* s = reinterpret_cast<Session*>(handle);
  try {
    if (frameAt < 0 || frameAt + 480 > 1139 || foveaAt < 0 || foveaAt + 441 > 1139) throw std::string("offsets");
    auto a = floats(e, frame), c = floats(e, fovea);
    s->frame->write(0, a.data(), a.size());
    s->frame->run();
    s->fovea->write(0, c.data(), c.size());
    s->fovea->run();
    auto x = floats(e, embeds);
    if (x.size() != 1139 * 1024) throw std::string("embeddings length");
    std::copy(s->frame->out.begin(), s->frame->out.end(), x.begin() + frameAt * 1024);
    std::copy(s->fovea->out.begin(), s->fovea->out.end(), x.begin() + foveaAt * 1024);
    Graph& b = *s->backbone;
    b.write(0, x.data(), x.size());
    jfloatArray side[] = {cos, sin, valid};
    for (int j = 0; j < 3; ++j) {
      auto v = floats(e, side[j]);
      b.write(1 + j, v.data(), v.size());
    }
    b.run();
    jfloatArray result = e->NewFloatArray(b.out.size());
    e->SetFloatArrayRegion(result, 0, b.out.size(), b.out.data());
    return result;
  } catch (const std::string& m) {
    fail(e, m);
    return nullptr;
  }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_johnrocky_hfmodels_samples_dexter_Native_close(JNIEnv*, jclass, jlong handle) {
  delete reinterpret_cast<Session*>(handle);
}
