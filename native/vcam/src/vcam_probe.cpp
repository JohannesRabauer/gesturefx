// Test reader: finds a video capture device by name through Media Foundation (as any camera app does), grabs frames
// and writes one as a BMP. Usage: vcam_probe [name] [out.bmp]
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mfreadwrite.h>
#include <mferror.h>
#include <wrl/client.h>

#include <cstdio>
#include <cstdint>
#include <string>
#include <vector>

using Microsoft::WRL::ComPtr;

int wmain(int argc, wchar_t** argv) {
    std::wstring want = argc > 1 ? argv[1] : L"GestureFX Camera";
    const wchar_t* out = argc > 2 ? argv[2] : L"probe.bmp";
    CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    MFStartup(MF_VERSION);
    ComPtr<IMFAttributes> a;
    MFCreateAttributes(&a, 1);
    a->SetGUID(MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE, MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_GUID);
    IMFActivate** devs = nullptr;
    UINT32 n = 0;
    HRESULT hr = MFEnumDeviceSources(a.Get(), &devs, &n);
    printf("MFEnumDeviceSources hr=0x%08lx, %u device(s)\n", hr, n);
    IMFActivate* pick = nullptr;
    for (UINT32 i = 0; i < n; i++) {
        WCHAR* nm = nullptr;
        UINT32 len = 0;
        devs[i]->GetAllocatedString(MF_DEVSOURCE_ATTRIBUTE_FRIENDLY_NAME, &nm, &len);
        printf("  [%u] %ls\n", i, nm ? nm : L"?");
        if (nm && !pick && std::wstring(nm).find(want) != std::wstring::npos) pick = devs[i];
        CoTaskMemFree(nm);
    }
    if (!pick) { printf("NOT FOUND: %ls\n", want.c_str()); return 1; }
    ComPtr<IMFMediaSource> src;
    hr = pick->ActivateObject(IID_PPV_ARGS(&src));
    printf("ActivateObject hr=0x%08lx\n", hr);
    if (FAILED(hr)) return 2;
    ComPtr<IMFAttributes> ra;
    MFCreateAttributes(&ra, 1);
    ra->SetUINT32(MF_SOURCE_READER_ENABLE_VIDEO_PROCESSING, TRUE);
    ComPtr<IMFSourceReader> rd;
    hr = MFCreateSourceReaderFromMediaSource(src.Get(), ra.Get(), &rd);
    printf("SourceReader hr=0x%08lx\n", hr);
    if (FAILED(hr)) return 2;
    ComPtr<IMFMediaType> want_t;
    MFCreateMediaType(&want_t);
    want_t->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video);
    want_t->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_RGB32);
    hr = rd->SetCurrentMediaType((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, nullptr, want_t.Get());
    printf("SetCurrentMediaType RGB32 hr=0x%08lx\n", hr);
    ComPtr<IMFMediaType> cur;
    rd->GetCurrentMediaType((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, &cur);
    UINT32 w = 0, h = 0;
    if (cur) MFGetAttributeSize(cur.Get(), MF_MT_FRAME_SIZE, &w, &h);
    printf("stream %ux%u\n", w, h);
    int got = 0;
    LONGLONG t0 = 0, t1 = 0;
    DWORD start = GetTickCount();
    std::vector<uint8_t> last;
    while (got < 90 && GetTickCount() - start < 15000) {
        DWORD si = 0, fl = 0;
        LONGLONG ts = 0;
        ComPtr<IMFSample> s;
        hr = rd->ReadSample((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, 0, &si, &fl, &ts, &s);
        if (FAILED(hr)) { printf("ReadSample hr=0x%08lx\n", hr); return 3; }
        if (fl & MF_SOURCE_READERF_ENDOFSTREAM) { printf("end of stream\n"); break; }
        if (!s) continue;
        if (got == 0) t0 = ts;
        t1 = ts;
        got++;
        if (got >= 5) {
            ComPtr<IMFMediaBuffer> b;
            s->ConvertToContiguousBuffer(&b);
            BYTE* d = nullptr;
            DWORD len = 0;
            b->Lock(&d, nullptr, &len);
            last.assign(d, d + len);
            b->Unlock();
        }
    }
    double secs = (t1 - t0) / 1e7;
    printf("frames=%d over %.2fs => %.1f fps\n", got, secs, secs > 0 ? (got - 1) / secs : 0.0);
    if (!last.empty() && w && h) {
        // RGB32 from the reader may be bottom-up (negative stride); report mean colour and write the BMP as received
        uint64_t sr = 0, sg = 0, sb = 0, px = (uint64_t)w * h;
        for (uint64_t i = 0; i < px && i * 4 + 2 < last.size(); i++) { sb += last[i * 4]; sg += last[i * 4 + 1]; sr += last[i * 4 + 2]; }
        printf("mean colour R=%llu G=%llu B=%llu\n", (unsigned long long)(sr / px), (unsigned long long)(sg / px), (unsigned long long)(sb / px));
        BITMAPFILEHEADER bf = {0x4D42, (DWORD)(54 + w * h * 4), 0, 0, 54};
        BITMAPINFOHEADER bi = {sizeof bi, (LONG)w, -(LONG)h, 1, 32, BI_RGB, w * h * 4, 0, 0, 0, 0};
        FILE* f = _wfopen(out, L"wb");
        if (f) {
            fwrite(&bf, sizeof bf, 1, f);
            fwrite(&bi, sizeof bi, 1, f);
            fwrite(last.data(), 1, (size_t)w * h * 4, f);
            fclose(f);
            printf("wrote %ls\n", out);
        }
    }
    src->Shutdown();
    MFShutdown();
    return got > 10 ? 0 : 4;
}
