// Helper for the GestureFX virtual camera.
//
//   gfxvcam_host run [--name "GestureFX Camera"]   create the virtual camera (session lifetime), print READY, stay until
//                                                  stdin is closed, then remove it. The Java app starts it like this.
//   gfxvcam_host list                              print the DirectShow cameras as "CAM <index> <name>" (same order as
//                                                  OpenCV's CAP_DSHOW index)
//   gfxvcam_host register [user|machine]           register the COM class of gfxvcam.dll (next to this exe)
//   gfxvcam_host unregister [user|machine]
//
// mfvirtualcamera.h is not in older Windows SDKs, so the one interface needed is declared here (vtable order from the
// Windows 11 SDK) and MFCreateVirtualCamera is looked up in mfsensorgroup.dll at run time.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mferror.h>
#include <dshow.h>

#include <cstdio>
#include <string>
#include <initguid.h>

DEFINE_GUID(CLSID_GfxVCamSource, 0x5c1e5d5a, 0x8b71, 0x4f0b, 0x9b, 0x3e, 0x6a, 0x0b, 0x6e, 0x2a, 0x9c, 0x11);
DEFINE_GUID(KSCATEGORY_VIDEO_CAMERA_, 0xe5323777, 0xf976, 0x4f5b, 0x9b, 0x55, 0xb9, 0x46, 0x99, 0xc4, 0x6e, 0x44);
static const wchar_t* kClsid = L"{5C1E5D5A-8B71-4F0B-9B3E-6A0B6E2A9C11}";

struct IMFVirtualCamera : public IMFAttributes {
    virtual HRESULT STDMETHODCALLTYPE AddDeviceSourceInfo(LPCWSTR) = 0;
    virtual HRESULT STDMETHODCALLTYPE AddProperty(const void*, ULONG, const BYTE*, ULONG) = 0;
    virtual HRESULT STDMETHODCALLTYPE AddRegistryEntry(LPCWSTR, LPCWSTR, DWORD, const BYTE*, ULONG) = 0;
    virtual HRESULT STDMETHODCALLTYPE Start(IMFAsyncCallback*) = 0;
    virtual HRESULT STDMETHODCALLTYPE Stop() = 0;
    virtual HRESULT STDMETHODCALLTYPE Remove() = 0;
    virtual HRESULT STDMETHODCALLTYPE GetMediaSource(IMFMediaSource**) = 0;
};
typedef HRESULT(WINAPI* PFN_MFCreateVirtualCamera)(int type, int lifetime, int access, LPCWSTR name, LPCWSTR id, const GUID* cats, ULONG n, IMFVirtualCamera** out);

static std::wstring ExeDir() {
    wchar_t p[MAX_PATH];
    GetModuleFileNameW(nullptr, p, MAX_PATH);
    std::wstring s = p;
    return s.substr(0, s.find_last_of(L'\\'));
}

static int RegisterCom(bool machine, bool remove) {
    HKEY root = machine ? HKEY_LOCAL_MACHINE : HKEY_CURRENT_USER;
    std::wstring key = std::wstring(L"Software\\Classes\\CLSID\\") + kClsid;
    if (remove) {
        LSTATUS r = RegDeleteTreeW(root, key.c_str());
        printf(r == ERROR_SUCCESS || r == ERROR_FILE_NOT_FOUND ? "UNREGISTERED\n" : "ERROR delete %ld\n", (long)r);
        return 0;
    }
    std::wstring dll = ExeDir() + L"\\gfxvcam.dll";
    if (GetFileAttributesW(dll.c_str()) == INVALID_FILE_ATTRIBUTES) { printf("ERROR gfxvcam.dll not found next to the exe\n"); return 2; }
    HKEY k;
    LSTATUS r = RegCreateKeyExW(root, (key + L"\\InprocServer32").c_str(), 0, nullptr, 0, KEY_WRITE, nullptr, &k, nullptr);
    if (r != ERROR_SUCCESS) { printf("ERROR registry %ld (admin rights needed for machine)\n", (long)r); return 2; }
    RegSetValueExW(k, nullptr, 0, REG_SZ, (const BYTE*)dll.c_str(), (DWORD)((dll.size() + 1) * 2));
    const wchar_t* tm = L"Both";
    RegSetValueExW(k, L"ThreadingModel", 0, REG_SZ, (const BYTE*)tm, (DWORD)((wcslen(tm) + 1) * 2));
    RegCloseKey(k);
    HKEY k2;
    if (RegCreateKeyExW(root, key.c_str(), 0, nullptr, 0, KEY_WRITE, nullptr, &k2, nullptr) == ERROR_SUCCESS) {
        const wchar_t* nm = L"GestureFX virtual camera source";
        RegSetValueExW(k2, nullptr, 0, REG_SZ, (const BYTE*)nm, (DWORD)((wcslen(nm) + 1) * 2));
        RegCloseKey(k2);
    }
    printf("REGISTERED %s\n", machine ? "machine" : "user");
    return 0;
}

static int ListCameras() {
    CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    ICreateDevEnum* dev = nullptr;
    if (FAILED(CoCreateInstance(CLSID_SystemDeviceEnum, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&dev)))) { printf("ERROR no device enumerator\n"); return 2; }
    IEnumMoniker* en = nullptr;
    if (dev->CreateClassEnumerator(CLSID_VideoInputDeviceCategory, &en, 0) != S_OK) { dev->Release(); printf("END\n"); return 0; }
    IMoniker* mon = nullptr;
    for (int i = 0; en->Next(1, &mon, nullptr) == S_OK; i++) {
        std::string name = "?";
        IPropertyBag* bag = nullptr;
        if (SUCCEEDED(mon->BindToStorage(nullptr, nullptr, IID_PPV_ARGS(&bag)))) {
            VARIANT v;
            VariantInit(&v);
            if (SUCCEEDED(bag->Read(L"FriendlyName", &v, nullptr)) && v.vt == VT_BSTR) {
                int n = WideCharToMultiByte(CP_UTF8, 0, v.bstrVal, -1, nullptr, 0, nullptr, nullptr);
                name.assign(n > 1 ? n - 1 : 0, '\0');
                WideCharToMultiByte(CP_UTF8, 0, v.bstrVal, -1, name.data(), n, nullptr, nullptr);
            }
            VariantClear(&v);
            bag->Release();
        }
        printf("CAM %d %s\n", i, name.c_str());
        mon->Release();
    }
    en->Release();
    dev->Release();
    printf("END\n");
    return 0;
}

static int Run(const std::wstring& name) {
    {   // Frame Server runs as LocalService and only sees machine-wide COM registrations
        HKEY k;
        std::wstring key = std::wstring(L"Software\\Classes\\CLSID\\") + kClsid + L"\\InprocServer32";
        if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, key.c_str(), 0, KEY_READ, &k) != ERROR_SUCCESS) {
            printf("ERROR NOT_REGISTERED (run tools\\setup-vcam.ps1 once, it asks for admin rights)\n");
            return 3;
        }
        RegCloseKey(k);
    }
    if (FAILED(CoInitializeEx(nullptr, COINIT_MULTITHREADED))) { printf("ERROR CoInitializeEx\n"); return 2; }
    HRESULT hr = MFStartup(MF_VERSION);
    if (FAILED(hr)) { printf("ERROR MFStartup 0x%08lx\n", hr); return 2; }
    HMODULE m = LoadLibraryW(L"mfsensorgroup.dll");
    auto create = m ? (PFN_MFCreateVirtualCamera)GetProcAddress(m, "MFCreateVirtualCamera") : nullptr;
    if (!create) { printf("ERROR MFCreateVirtualCamera not available (needs Windows 11)\n"); return 2; }
    IMFVirtualCamera* cam = nullptr;
    // type 0 = software camera source, lifetime 0 = session (gone when this process ends), access 0 = current user
    hr = create(0, 0, 0, name.c_str(), kClsid, &KSCATEGORY_VIDEO_CAMERA_, 1, &cam);
    if (FAILED(hr)) { printf("ERROR MFCreateVirtualCamera 0x%08lx\n", hr); return 2; }
    hr = cam->Start(nullptr);
    if (FAILED(hr)) { printf("ERROR Start 0x%08lx\n", hr); cam->Remove(); cam->Release(); return 2; }
    printf("READY %ls\n", name.c_str());
    fflush(stdout);
    // stay until the parent closes our stdin (or dies)
    char buf[256];
    while (fread(buf, 1, sizeof buf, stdin) > 0) {}
    cam->Stop();
    cam->Remove();
    cam->Release();
    MFShutdown();
    printf("REMOVED\n");
    return 0;
}

int wmain(int argc, wchar_t** argv) {
    std::wstring cmd = argc > 1 ? argv[1] : L"run";
    if (cmd == L"list") return ListCameras();
    if (cmd == L"register" || cmd == L"unregister") {
        bool machine = argc > 2 && std::wstring(argv[2]) == L"machine";
        return RegisterCom(machine, cmd == L"unregister");
    }
    std::wstring name = L"GestureFX Camera";
    for (int i = 1; i + 1 < argc; i++) if (std::wstring(argv[i]) == L"--name") name = argv[i + 1];
    return Run(name);
}
