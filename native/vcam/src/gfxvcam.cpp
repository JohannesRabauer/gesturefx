// GestureFX virtual camera: a Media Foundation "Frame Server custom media source".
//
// Windows 11 can host a camera source of its own (MFCreateVirtualCamera). This DLL is that source: it exposes a
// 1280x720 NV12 stream at 30 fps whose pictures it reads from the shared frame file that the Java app writes
// (see frame_shm.h). Without a writer it shows a dark placeholder. Registered as COM class CLSID_GfxVCamSource.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <mmsystem.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mferror.h>
#include <ks.h>
#include <ksmedia.h>
#include <devicetopology.h>  // IKsControl
#include <wrl/client.h>
#include <wrl/implements.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <deque>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "frame_shm.h"
#include <initguid.h>

using Microsoft::WRL::ChainInterfaces;
using Microsoft::WRL::ComPtr;
using Microsoft::WRL::Make;
using Microsoft::WRL::RuntimeClass;
using Microsoft::WRL::RuntimeClassFlags;
using Microsoft::WRL::ClassicCom;

// {5C1E5D5A-8B71-4F0B-9B3E-6A0B6E2A9C11}
DEFINE_GUID(CLSID_GfxVCamSource, 0x5c1e5d5a, 0x8b71, 0x4f0b, 0x9b, 0x3e, 0x6a, 0x0b, 0x6e, 0x2a, 0x9c, 0x11);

static HMODULE g_module;
static std::atomic<long> g_objects{0};

static std::wstring DataDir() {
    wchar_t b[MAX_PATH];
    DWORD n = GetEnvironmentVariableW(L"ProgramData", b, MAX_PATH);
    return (n > 0 && n < MAX_PATH ? std::wstring(b) : std::wstring(L"C:\\ProgramData")) + L"\\GestureFX";
}

// ------------------------------------------------------------------------------------------------ logging
static std::string G(const GUID& g) {
    char b[64];
    _snprintf_s(b, sizeof b, _TRUNCATE, "{%08lX-%04X-%04X-%02X%02X-%02X%02X%02X%02X%02X%02X}", g.Data1, g.Data2, g.Data3, g.Data4[0], g.Data4[1], g.Data4[2], g.Data4[3], g.Data4[4], g.Data4[5], g.Data4[6], g.Data4[7]);
    return b;
}

static void Log(const char* fmt, ...) {
    char buf[512];
    va_list ap;
    va_start(ap, fmt);
    _vsnprintf_s(buf, sizeof buf, _TRUNCATE, fmt, ap);
    va_end(ap);
    OutputDebugStringA("[gfxvcam] ");
    OutputDebugStringA(buf);
    OutputDebugStringA("\n");
    static std::wstring path = DataDir() + L"\\vcam-source.log";
    if (path.empty()) return;
    HANDLE f = CreateFileW(path.c_str(), FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (f == INVALID_HANDLE_VALUE) return;
    SYSTEMTIME st;
    GetLocalTime(&st);
    char line[640];
    int n = _snprintf_s(line, sizeof line, _TRUNCATE, "%02d:%02d:%02d.%03d [%lu] %s\r\n", st.wHour, st.wMinute, st.wSecond, st.wMilliseconds, GetCurrentProcessId(), buf);
    DWORD w;
    WriteFile(f, line, n, &w, nullptr);
    CloseHandle(f);
}

// ------------------------------------------------------------------------------------------------ frame reader
// Maps the shared frame file and converts the newest BGR24 picture to NV12 at the camera's output size.
class FrameReader {
public:
    ~FrameReader() { Close(); }

    // fills nv12 (kOutW * kOutH * 3 / 2 bytes); returns true when a live frame was written
    bool Read(uint8_t* nv12) {
        if (!view_ && now() - lastTry_ > 500) Open();
        if (view_) {
            const gfx::Header* h = reinterpret_cast<const gfx::Header*>(view_);
            uint64_t c = h->counter;
            if (h->magic == gfx::kMagic && h->version == gfx::kVersion && h->format == gfx::kFormatBgr24 && h->width >= 16 && h->height >= 16 &&
                (uint64_t)h->width * h->height * 3 <= gfx::kMaxInput && (uint64_t)gfx::kHeaderSize + (uint64_t)h->width * h->height * 3 <= size_) {
                if (c != lastCounter_) {
                    lastCounter_ = c;
                    lastChange_ = now();
                }
                if (now() - lastChange_ < 1500) {
                    Convert(view_ + gfx::kHeaderSize, h->width, h->height, nv12);
                    return true;
                }
            } else if (now() - lastTry_ > 500) {
                Close();  // file replaced / resized: map it again
            }
        }
        Placeholder(nv12);
        return false;
    }

private:
    static int64_t now() { return (int64_t)GetTickCount64(); }

    void Open() {
        lastTry_ = now();
        std::wstring path = DataDir() + L"\\vcam.frame";
        file_ = CreateFileW(path.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
        if (file_ == INVALID_HANDLE_VALUE) { file_ = nullptr; return; }
        LARGE_INTEGER sz;
        if (!GetFileSizeEx(file_, &sz) || sz.QuadPart < gfx::kHeaderSize + 16 * 16 * 3) { Close(); return; }
        size_ = (uint64_t)sz.QuadPart;
        map_ = CreateFileMappingW(file_, nullptr, PAGE_READONLY, 0, 0, nullptr);
        if (!map_) { Close(); return; }
        view_ = (const uint8_t*)MapViewOfFile(map_, FILE_MAP_READ, 0, 0, 0);
        if (!view_) { Close(); return; }
        Log("frame file mapped (%llu bytes)", (unsigned long long)size_);
    }

    void Close() {
        if (view_) UnmapViewOfFile(view_);
        if (map_) CloseHandle(map_);
        if (file_) CloseHandle(file_);
        view_ = nullptr;
        map_ = file_ = nullptr;
        size_ = 0;
        lastCounter_ = ~0ull;
    }

    static void Placeholder(uint8_t* nv12) {
        const size_t ys = (size_t)gfx::kOutW * gfx::kOutH;
        memset(nv12, 40, ys);              // dark grey
        memset(nv12 + ys, 128, ys / 2);    // neutral chroma
    }

    // BGR24 (sw x sh) -> NV12 (kOutW x kOutH), BT.601 limited range, nearest-neighbour scaling, 2x2 chroma average
    static void Convert(const uint8_t* src, uint32_t sw, uint32_t sh, uint8_t* nv12) {
        const uint32_t W = gfx::kOutW, H = gfx::kOutH;
        uint8_t* yp = nv12;
        uint8_t* uvp = nv12 + (size_t)W * H;
        static thread_local std::vector<uint32_t> xmap;
        if (xmap.size() != W) {
            xmap.resize(W);
        }
        for (uint32_t x = 0; x < W; x++) xmap[x] = (uint32_t)((uint64_t)x * sw / W) * 3;
        for (uint32_t y = 0; y < H; y += 2) {
            const uint8_t* r0 = src + (size_t)((uint64_t)y * sh / H) * sw * 3;
            const uint8_t* r1 = src + (size_t)((uint64_t)(y + 1) * sh / H) * sw * 3;
            uint8_t* y0 = yp + (size_t)y * W;
            uint8_t* y1 = y0 + W;
            uint8_t* uv = uvp + (size_t)(y / 2) * W;
            for (uint32_t x = 0; x < W; x += 2) {
                const uint8_t* p00 = r0 + xmap[x];
                const uint8_t* p01 = r0 + xmap[x + 1];
                const uint8_t* p10 = r1 + xmap[x];
                const uint8_t* p11 = r1 + xmap[x + 1];
                const uint8_t* ps[4] = {p00, p01, p10, p11};
                int rs = 0, gs = 0, bs = 0;
                for (int k = 0; k < 4; k++) {
                    int b = ps[k][0], g = ps[k][1], r = ps[k][2];
                    rs += r; gs += g; bs += b;
                    int yy = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                    (k < 2 ? y0 : y1)[x + (k & 1)] = (uint8_t)yy;
                }
                int r = rs >> 2, g = gs >> 2, b = bs >> 2;
                uv[x] = (uint8_t)std::clamp(((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128, 16, 240);
                uv[x + 1] = (uint8_t)std::clamp(((112 * r - 94 * g - 18 * b + 128) >> 8) + 128, 16, 240);
            }
        }
    }

    HANDLE file_ = nullptr, map_ = nullptr;
    const uint8_t* view_ = nullptr;
    uint64_t size_ = 0, lastCounter_ = ~0ull;
    int64_t lastTry_ = 0, lastChange_ = 0;
};

// ------------------------------------------------------------------------------------------------ media stream
class MediaStream : public RuntimeClass<RuntimeClassFlags<ClassicCom>, ChainInterfaces<IMFMediaStream2, IMFMediaStream, IMFMediaEventGenerator>, IKsControl> {
public:
    HRESULT Initialize(IMFMediaSource* parent, IMFStreamDescriptor* sd) {
        parent_ = parent;
        sd_ = sd;
        g_objects++;
        return MFCreateEventQueue(&queue_);
    }
    ~MediaStream() { Stop(); g_objects--; }

    void Detach() {
        Stop();
        std::lock_guard<std::mutex> l(mu_);
        parent_ = nullptr;
        if (queue_) queue_->Shutdown();
    }

    void Start() {
        std::lock_guard<std::mutex> l(mu_);
        if (running_) return;
        running_ = true;
        queue_->QueueEventParamVar(MEStreamStarted, GUID_NULL, S_OK, nullptr);
        worker_ = std::thread([this] { Run(); });
    }

    void Stop() {
        std::thread t;
        {
            std::lock_guard<std::mutex> l(mu_);
            if (!running_) return;
            running_ = false;
            t = std::move(worker_);
        }
        if (t.joinable()) t.join();
        std::lock_guard<std::mutex> l(mu_);
        tokens_.clear();
        if (queue_) queue_->QueueEventParamVar(MEStreamStopped, GUID_NULL, S_OK, nullptr);
    }

    // IMFMediaEventGenerator
    STDMETHODIMP GetEvent(DWORD flags, IMFMediaEvent** ev) override { return Q()->GetEvent(flags, ev); }
    STDMETHODIMP BeginGetEvent(IMFAsyncCallback* cb, IUnknown* st) override { return Q()->BeginGetEvent(cb, st); }
    STDMETHODIMP EndGetEvent(IMFAsyncResult* r, IMFMediaEvent** ev) override { return Q()->EndGetEvent(r, ev); }
    STDMETHODIMP QueueEvent(MediaEventType t, REFGUID ext, HRESULT hr, const PROPVARIANT* v) override { return Q()->QueueEventParamVar(t, ext, hr, v); }

    // IMFMediaStream
    STDMETHODIMP GetMediaSource(IMFMediaSource** src) override;
    STDMETHODIMP GetStreamDescriptor(IMFStreamDescriptor** sd) override {
        if (!sd) return E_POINTER;
        *sd = sd_.Get();
        sd_->AddRef();
        return S_OK;
    }
    STDMETHODIMP RequestSample(IUnknown* token) override {
        std::lock_guard<std::mutex> l(mu_);
        if (!running_) return MF_E_INVALIDREQUEST;
        sawTokens_ = true;
        if (tokens_.size() < 8) tokens_.push_back(token);  // token may be null
        return S_OK;
    }

    // IMFMediaStream2
    STDMETHODIMP SetStreamState(MF_STREAM_STATE st) override {
        switch (st) {
            case MF_STREAM_STATE_RUNNING: Start(); break;
            case MF_STREAM_STATE_STOPPED:
            case MF_STREAM_STATE_PAUSED: Stop(); break;
            default: return E_INVALIDARG;
        }
        return S_OK;
    }
    STDMETHODIMP GetStreamState(MF_STREAM_STATE* st) override {
        if (!st) return E_POINTER;
        std::lock_guard<std::mutex> l(mu_);
        *st = running_ ? MF_STREAM_STATE_RUNNING : MF_STREAM_STATE_STOPPED;
        return S_OK;
    }

    // IKsControl
    STDMETHODIMP KsProperty(PKSPROPERTY, ULONG, LPVOID, ULONG, ULONG*) override { return HRESULT_FROM_WIN32(ERROR_SET_NOT_FOUND); }
    STDMETHODIMP KsMethod(PKSMETHOD, ULONG, LPVOID, ULONG, ULONG*) override { return HRESULT_FROM_WIN32(ERROR_SET_NOT_FOUND); }
    STDMETHODIMP KsEvent(PKSEVENT, ULONG, LPVOID, ULONG, ULONG*) override { return HRESULT_FROM_WIN32(ERROR_SET_NOT_FOUND); }

private:
    IMFMediaEventQueue* Q() { return queue_.Get(); }

    void Run() {
        timeBeginPeriod(1);
        const size_t size = (size_t)gfx::kOutW * gfx::kOutH * 3 / 2;
        const auto period = std::chrono::microseconds(1000000 / gfx::kFps);
        auto next = std::chrono::steady_clock::now();
        uint64_t n = 0;
        auto started = std::chrono::steady_clock::now();
        for (;;) {
            ComPtr<IUnknown> token;
            bool send;
            {
                std::lock_guard<std::mutex> l(mu_);
                if (!running_) break;
                // pull mode: one sample per request; push mode (no requests ever seen): one per tick
                if (!tokens_.empty()) {
                    token = tokens_.front();
                    tokens_.pop_front();
                    send = true;
                } else {
                    send = !sawTokens_ && std::chrono::steady_clock::now() - started > std::chrono::milliseconds(1500);
                }
            }
            if (send) {
                ComPtr<IMFMediaBuffer> buf;
                ComPtr<IMFSample> sample;
                if (SUCCEEDED(MFCreateMemoryBuffer((DWORD)size, &buf)) && SUCCEEDED(MFCreateSample(&sample))) {
                    BYTE* data = nullptr;
                    if (SUCCEEDED(buf->Lock(&data, nullptr, nullptr))) {
                        bool live = reader_.Read(data);
                        buf->Unlock();
                        buf->SetCurrentLength((DWORD)size);
                        sample->AddBuffer(buf.Get());
                        sample->SetSampleTime(MFGetSystemTime());
                        sample->SetSampleDuration(10000000 / gfx::kFps);
                        sample->SetUINT32(MFSampleExtension_CleanPoint, TRUE);
                        if (token) sample->SetUnknown(MFSampleExtension_Token, token.Get());
                        queue_->QueueEventParamUnk(MEMediaSample, GUID_NULL, S_OK, sample.Get());
                        if (n++ % 150 == 0) Log("sample %llu (%s, %s)", (unsigned long long)n, live ? "live" : "placeholder", token ? "pull" : "push");
                    }
                }
            }
            next += period;
            auto now = std::chrono::steady_clock::now();
            if (next < now - period * 4) next = now;  // fell far behind: resync
            std::this_thread::sleep_until(next);
        }
        timeEndPeriod(1);
    }

    IMFMediaSource* parent_ = nullptr;  // weak: the source owns the stream; cleared by Detach()
    ComPtr<IMFStreamDescriptor> sd_;
    ComPtr<IMFMediaEventQueue> queue_;
    std::mutex mu_;
    std::thread worker_;
    bool running_ = false, sawTokens_ = false;
    std::deque<ComPtr<IUnknown>> tokens_;
    FrameReader reader_;
};

// ------------------------------------------------------------------------------------------------ media source
class MediaSource : public RuntimeClass<RuntimeClassFlags<ClassicCom>, ChainInterfaces<IMFMediaSourceEx, IMFMediaSource, IMFMediaEventGenerator>,
                                        IMFGetService, IKsControl, IMFSampleAllocatorControl> {
public:
    HRESULT Initialize() {
        g_objects++;
        HRESULT hr = MFCreateEventQueue(&queue_);
        if (FAILED(hr)) return hr;
        hr = MFCreateAttributes(&attrs_, 4);
        if (FAILED(hr)) return hr;

        ComPtr<IMFMediaType> mt;
        MFCreateMediaType(&mt);
        mt->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video);
        mt->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_NV12);
        MFSetAttributeSize(mt.Get(), MF_MT_FRAME_SIZE, gfx::kOutW, gfx::kOutH);
        MFSetAttributeRatio(mt.Get(), MF_MT_FRAME_RATE, gfx::kFps, 1);
        MFSetAttributeRatio(mt.Get(), MF_MT_FRAME_RATE_RANGE_MAX, gfx::kFps, 1);
        MFSetAttributeRatio(mt.Get(), MF_MT_FRAME_RATE_RANGE_MIN, gfx::kFps, 1);
        MFSetAttributeRatio(mt.Get(), MF_MT_PIXEL_ASPECT_RATIO, 1, 1);
        mt->SetUINT32(MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive);
        mt->SetUINT32(MF_MT_ALL_SAMPLES_INDEPENDENT, TRUE);
        mt->SetUINT32(MF_MT_DEFAULT_STRIDE, gfx::kOutW);
        mt->SetUINT32(MF_MT_SAMPLE_SIZE, gfx::kOutW * gfx::kOutH * 3 / 2);
        mt->SetUINT32(MF_MT_VIDEO_NOMINAL_RANGE, MFNominalRange_16_235);
        mt->SetUINT32(MF_MT_YUV_MATRIX, MFVideoTransferMatrix_BT601);
        mt->SetUINT32(MF_MT_AVG_BITRATE, gfx::kOutW * gfx::kOutH * 12 * gfx::kFps);

        IMFMediaType* types[] = {mt.Get()};
        ComPtr<IMFStreamDescriptor> sd;
        hr = MFCreateStreamDescriptor(0, 1, types, &sd);
        if (FAILED(hr)) return hr;
        ComPtr<IMFMediaTypeHandler> h;
        sd->GetMediaTypeHandler(&h);
        h->SetCurrentMediaType(mt.Get());
        {
            const GUID& g = PINNAME_VIDEO_CAPTURE;
            Log("PINNAME_VIDEO_CAPTURE = {%08lX-%04X-%04X-%02X%02X}", g.Data1, g.Data2, g.Data3, g.Data4[0], g.Data4[1]);
        }
        sd->SetGUID(MF_DEVICESTREAM_STREAM_CATEGORY, PINNAME_VIDEO_CAPTURE);
        sd->SetUINT32(MF_DEVICESTREAM_STREAM_ID, 0);
        sd->SetUINT32(MF_DEVICESTREAM_FRAMESERVER_SHARED, 1);
        sd->SetUINT32(MF_DEVICESTREAM_ATTRIBUTE_FRAMESOURCE_TYPES, MFFrameSourceTypes_Color);
        streamAttrs_ = sd;

        hr = MFCreatePresentationDescriptor(1, sd.GetAddressOf(), &pd_);
        if (FAILED(hr)) return hr;
        pd_->SelectStream(0);

        stream_ = Make<MediaStream>();
        hr = stream_->Initialize(static_cast<IMFMediaSource*>(this), sd.Get());
        Log("source initialised hr=0x%08lx", hr);
        return hr;
    }
    ~MediaSource() { Shutdown(); g_objects--; }

    // IMFMediaEventGenerator
    STDMETHODIMP GetEvent(DWORD flags, IMFMediaEvent** ev) override { return Q()->GetEvent(flags, ev); }
    STDMETHODIMP BeginGetEvent(IMFAsyncCallback* cb, IUnknown* st) override { return Q()->BeginGetEvent(cb, st); }
    STDMETHODIMP EndGetEvent(IMFAsyncResult* r, IMFMediaEvent** ev) override { return Q()->EndGetEvent(r, ev); }
    STDMETHODIMP QueueEvent(MediaEventType t, REFGUID ext, HRESULT hr, const PROPVARIANT* v) override { return Q()->QueueEventParamVar(t, ext, hr, v); }

    // IMFMediaSource
    STDMETHODIMP GetCharacteristics(DWORD* c) override {
        Log("GetCharacteristics");
        if (!c) return E_POINTER;
        *c = MFMEDIASOURCE_IS_LIVE;
        return S_OK;
    }
    STDMETHODIMP CreatePresentationDescriptor(IMFPresentationDescriptor** out) override {
        Log("CreatePresentationDescriptor");
        if (!out) return E_POINTER;
        if (!pd_) return MF_E_SHUTDOWN;
        return pd_->Clone(out);
    }
    STDMETHODIMP Start(IMFPresentationDescriptor* pd, const GUID* fmt, const PROPVARIANT* pos) override {
        if (!pd) return E_INVALIDARG;
        if (!stream_) return MF_E_SHUTDOWN;
        Log("source Start");
        PROPVARIANT v;
        PropVariantInit(&v);
        v.vt = VT_UNKNOWN;
        v.punkVal = static_cast<IMFMediaStream*>(stream_.Get());
        v.punkVal->AddRef();
        Q()->QueueEventParamVar(started_ ? MEUpdatedStream : MENewStream, GUID_NULL, S_OK, &v);
        PropVariantClear(&v);
        started_ = true;
        stream_->Start();
        PROPVARIANT none;
        PropVariantInit(&none);
        Q()->QueueEventParamVar(MESourceStarted, GUID_NULL, S_OK, pos ? pos : &none);
        return S_OK;
    }
    STDMETHODIMP Stop() override {
        if (!stream_) return MF_E_SHUTDOWN;
        Log("source Stop");
        stream_->Stop();
        Q()->QueueEventParamVar(MESourceStopped, GUID_NULL, S_OK, nullptr);
        return S_OK;
    }
    STDMETHODIMP Pause() override { return MF_E_INVALID_STATE_TRANSITION; }
    STDMETHODIMP Shutdown() override {
        Log("source Shutdown");
        if (stream_) {
            stream_->Detach();
            stream_.Reset();
        }
        if (queue_) {
            queue_->Shutdown();
            queue_.Reset();
        }
        return S_OK;
    }

    // IMFMediaSourceEx
    STDMETHODIMP GetSourceAttributes(IMFAttributes** a) override {
        Log("GetSourceAttributes");
        if (!a) return E_POINTER;
        *a = attrs_.Get();
        attrs_->AddRef();
        return S_OK;
    }
    STDMETHODIMP GetStreamAttributes(DWORD id, IMFAttributes** a) override {
        Log("GetStreamAttributes(%lu)", id);
        if (!a) return E_POINTER;
        if (id != 0 || !streamAttrs_) return MF_E_INVALIDSTREAMNUMBER;
        *a = streamAttrs_.Get();
        streamAttrs_->AddRef();
        return S_OK;
    }
    STDMETHODIMP SetD3DManager(IUnknown*) override { Log("SetD3DManager"); return S_OK; }

    // IMFGetService
    STDMETHODIMP GetService(REFGUID svc, REFIID riid, LPVOID*) override {
        Log("GetService %s %s", G(svc).c_str(), G(riid).c_str());
        return MF_E_UNSUPPORTED_SERVICE;
    }

    // IKsControl
    STDMETHODIMP KsProperty(PKSPROPERTY p, ULONG, LPVOID, ULONG, ULONG*) override {
        Log("KsProperty set=%s id=%lu flags=%lu", p ? G(p->Set).c_str() : "?", p ? p->Id : 0, p ? p->Flags : 0);
        return HRESULT_FROM_WIN32(ERROR_SET_NOT_FOUND);
    }
    STDMETHODIMP KsMethod(PKSMETHOD, ULONG, LPVOID, ULONG, ULONG*) override { Log("KsMethod"); return HRESULT_FROM_WIN32(ERROR_SET_NOT_FOUND); }
    STDMETHODIMP KsEvent(PKSEVENT e, ULONG, LPVOID, ULONG, ULONG*) override { Log("KsEvent set=%s id=%lu", e ? G(e->Set).c_str() : "?", e ? e->Id : 0); return HRESULT_FROM_WIN32(ERROR_SET_NOT_FOUND); }

    // IMFSampleAllocatorControl
    STDMETHODIMP SetDefaultAllocator(DWORD, IUnknown*) override { Log("SetDefaultAllocator"); return S_OK; }
    STDMETHODIMP GetAllocatorUsage(DWORD id, DWORD* inputId, MFSampleAllocatorUsage* usage) override {
        Log("GetAllocatorUsage");
        if (!inputId || !usage) return E_POINTER;
        *inputId = id;
        *usage = MFSampleAllocatorUsage_DoesNotAllocate;
        return S_OK;
    }

private:
    IMFMediaEventQueue* Q() { return queue_.Get(); }

    ComPtr<IMFMediaEventQueue> queue_;
    ComPtr<IMFAttributes> attrs_;
    ComPtr<IMFStreamDescriptor> streamAttrs_;
    ComPtr<IMFPresentationDescriptor> pd_;
    ComPtr<MediaStream> stream_;
    bool started_ = false;
};

STDMETHODIMP MediaStream::GetMediaSource(IMFMediaSource** src) {
    if (!src) return E_POINTER;
    std::lock_guard<std::mutex> l(mu_);
    if (!parent_) return MF_E_SHUTDOWN;
    *src = parent_;
    parent_->AddRef();
    return S_OK;
}

// ------------------------------------------------------------------------------------------------ activator (the COM class apps create)
#define FWD(call) return attrs_->call
class Activator : public RuntimeClass<RuntimeClassFlags<ClassicCom>, ChainInterfaces<IMFActivate, IMFAttributes>> {
public:
    Activator() { MFCreateAttributes(&attrs_, 4); g_objects++; }
    ~Activator() { g_objects--; }

    STDMETHODIMP ActivateObject(REFIID riid, void** ppv) override {
        if (!ppv) return E_POINTER;
        Log("ActivateObject riid=%s", G(riid).c_str());
        if (!source_) {
            ComPtr<MediaSource> s = Make<MediaSource>();
            HRESULT hr = s->Initialize();
            if (FAILED(hr)) return hr;
            source_ = s;
        }
        return source_.CopyTo(riid, ppv);
    }
    STDMETHODIMP ShutdownObject() override {
        if (source_) source_->Shutdown();
        source_.Reset();
        return S_OK;
    }
    STDMETHODIMP DetachObject() override {
        source_.Reset();
        return S_OK;
    }

    // IMFAttributes: forwarded to a plain attribute store
    STDMETHODIMP GetItem(REFGUID k, PROPVARIANT* v) override { FWD(GetItem(k, v)); }
    STDMETHODIMP GetItemType(REFGUID k, MF_ATTRIBUTE_TYPE* t) override { FWD(GetItemType(k, t)); }
    STDMETHODIMP CompareItem(REFGUID k, REFPROPVARIANT v, BOOL* r) override { FWD(CompareItem(k, v, r)); }
    STDMETHODIMP Compare(IMFAttributes* o, MF_ATTRIBUTES_MATCH_TYPE t, BOOL* r) override { FWD(Compare(o, t, r)); }
    STDMETHODIMP GetUINT32(REFGUID k, UINT32* v) override { FWD(GetUINT32(k, v)); }
    STDMETHODIMP GetUINT64(REFGUID k, UINT64* v) override { FWD(GetUINT64(k, v)); }
    STDMETHODIMP GetDouble(REFGUID k, double* v) override { FWD(GetDouble(k, v)); }
    STDMETHODIMP GetGUID(REFGUID k, GUID* v) override { FWD(GetGUID(k, v)); }
    STDMETHODIMP GetStringLength(REFGUID k, UINT32* n) override { FWD(GetStringLength(k, n)); }
    STDMETHODIMP GetString(REFGUID k, LPWSTR s, UINT32 n, UINT32* l) override { FWD(GetString(k, s, n, l)); }
    STDMETHODIMP GetAllocatedString(REFGUID k, LPWSTR* s, UINT32* l) override { FWD(GetAllocatedString(k, s, l)); }
    STDMETHODIMP GetBlobSize(REFGUID k, UINT32* n) override { FWD(GetBlobSize(k, n)); }
    STDMETHODIMP GetBlob(REFGUID k, UINT8* b, UINT32 n, UINT32* l) override { FWD(GetBlob(k, b, n, l)); }
    STDMETHODIMP GetAllocatedBlob(REFGUID k, UINT8** b, UINT32* n) override { FWD(GetAllocatedBlob(k, b, n)); }
    STDMETHODIMP GetUnknown(REFGUID k, REFIID r, LPVOID* p) override { FWD(GetUnknown(k, r, p)); }
    STDMETHODIMP SetItem(REFGUID k, REFPROPVARIANT v) override { FWD(SetItem(k, v)); }
    STDMETHODIMP DeleteItem(REFGUID k) override { FWD(DeleteItem(k)); }
    STDMETHODIMP DeleteAllItems() override { FWD(DeleteAllItems()); }
    STDMETHODIMP SetUINT32(REFGUID k, UINT32 v) override { FWD(SetUINT32(k, v)); }
    STDMETHODIMP SetUINT64(REFGUID k, UINT64 v) override { FWD(SetUINT64(k, v)); }
    STDMETHODIMP SetDouble(REFGUID k, double v) override { FWD(SetDouble(k, v)); }
    STDMETHODIMP SetGUID(REFGUID k, REFGUID v) override { FWD(SetGUID(k, v)); }
    STDMETHODIMP SetString(REFGUID k, LPCWSTR v) override { FWD(SetString(k, v)); }
    STDMETHODIMP SetBlob(REFGUID k, const UINT8* b, UINT32 n) override { FWD(SetBlob(k, b, n)); }
    STDMETHODIMP SetUnknown(REFGUID k, IUnknown* u) override { FWD(SetUnknown(k, u)); }
    STDMETHODIMP LockStore() override { FWD(LockStore()); }
    STDMETHODIMP UnlockStore() override { FWD(UnlockStore()); }
    STDMETHODIMP GetCount(UINT32* n) override { FWD(GetCount(n)); }
    STDMETHODIMP GetItemByIndex(UINT32 i, GUID* k, PROPVARIANT* v) override { FWD(GetItemByIndex(i, k, v)); }
    STDMETHODIMP CopyAllItems(IMFAttributes* d) override { FWD(CopyAllItems(d)); }

private:
    ComPtr<IMFAttributes> attrs_;
    ComPtr<MediaSource> source_;
};

// ------------------------------------------------------------------------------------------------ COM server
class Factory : public IClassFactory {
public:
    STDMETHODIMP QueryInterface(REFIID riid, void** ppv) override {
        if (riid == IID_IUnknown || riid == IID_IClassFactory) {
            *ppv = static_cast<IClassFactory*>(this);
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }
    STDMETHODIMP_(ULONG) AddRef() override { return 2; }
    STDMETHODIMP_(ULONG) Release() override { return 1; }
    STDMETHODIMP CreateInstance(IUnknown* outer, REFIID riid, void** ppv) override {
        if (outer) return CLASS_E_NOAGGREGATION;
        ComPtr<Activator> a = Make<Activator>();
        if (!a) return E_OUTOFMEMORY;
        return a.CopyTo(riid, ppv);
    }
    STDMETHODIMP LockServer(BOOL) override { return S_OK; }
};
static Factory g_factory;

BOOL APIENTRY DllMain(HMODULE m, DWORD reason, LPVOID) {
    if (reason == DLL_PROCESS_ATTACH) {
        g_module = m;
        DisableThreadLibraryCalls(m);
    }
    return TRUE;
}

STDAPI DllGetClassObject(REFCLSID clsid, REFIID riid, void** ppv) {
    if (clsid != CLSID_GfxVCamSource) return CLASS_E_CLASSNOTAVAILABLE;
    return g_factory.QueryInterface(riid, ppv);
}

STDAPI DllCanUnloadNow() { return g_objects.load() == 0 ? S_OK : S_FALSE; }
