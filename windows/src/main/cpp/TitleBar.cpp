// Windows App SDK 1.8，x64。窗口样式、非客户区绘制和系统命令始终交给 Windows。
#define WIN32_LEAN_AND_MEAN
#define UNICODE
#define _WIN32_WINNT 0x0A00
#include <windows.h>
#include <commctrl.h>
#include <roapi.h>
#include <winstring.h>
#include <jni.h>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <new>

namespace {
static_assert(sizeof(void*) == 8, "Share2Image requires Windows x64");
using WindowId = uint64_t;
struct RectInt32 { int x, y, width, height; };
constexpr int Caption = 4, Passthrough = 9;

// Microsoft.UI.winmd 1.8 的 WinRT ABI。槽号从 IUnknown、IInspectable 共 6 项之后开始。
// 限定在这个文件内，MinGW 可以直接使用，不需要安装 Visual Studio 或引入 XAML。
struct Object {
    IUnknown* ptr = nullptr;
    Object() = default;
    Object(const Object&) = delete;
    Object& operator=(const Object&) = delete;
    ~Object() { reset(); }

    void reset() {
        if (ptr) ptr->Release();
        ptr = nullptr;
    }

    HRESULT factory(PCWSTR name, PCWSTR guid) {
        HSTRING text = nullptr;
        GUID iid{};
        HRESULT hr = CLSIDFromString(guid, &iid);
        if (SUCCEEDED(hr)) hr = WindowsCreateString(name, (UINT32)wcslen(name), &text);
        if (SUCCEEDED(hr)) hr = RoGetActivationFactory(text, iid, (void**)&ptr);
        if (text) WindowsDeleteString(text);
        return hr;
    }

    HRESULT query(PCWSTR guid, Object& dest) const {
        GUID iid{};
        HRESULT hr = CLSIDFromString(guid, &iid);
        if (FAILED(hr) || !ptr) return E_NOINTERFACE;
        return ptr->QueryInterface(iid, (void**)&dest.ptr);
    }

    template<int slot, typename... Args>
    HRESULT call(Args... args) const {
        if (!ptr) return E_POINTER;
        using Function = HRESULT (STDMETHODCALLTYPE*)(IUnknown*, Args...);
        auto table = *reinterpret_cast<void***>(ptr);
        return reinterpret_cast<Function>(table[slot])(ptr, args...);
    }
};

// 请求由 Swing EDT 串行发起。窗口消息不接收外部指针，原生对象只在 HWND 所属线程上访问。
struct Request {
    HWND hwnd;
    bool attach;
    bool dark;
    const char* operation = "AWT window thread";
    HRESULT status = E_UNEXPECTED;
    jint metrics[5]{};
};
std::atomic<Request*> pending{nullptr};
UINT syncMessage() {
    static const UINT id = RegisterWindowMessageW(L"Share2Image.AppWindow.Sync.1");
    return id;
}

#define CHECK(name, expression) do { \
    request.operation = name; \
    HRESULT hr_ = (expression); \
    if (FAILED(hr_)) return hr_; \
} while (false)

struct TitleBar {
    Object controller, queue, window, bar, input, theme;
    HMODULE interop = nullptr;
    bool initialized = false;
    int appliedTheme = -1;

    HRESULT initialize(Request& request) {
        HRESULT hr = RoInitialize(RO_INIT_SINGLETHREADED);
        if (hr == RPC_E_CHANGED_MODE) hr = RoInitialize(RO_INIT_MULTITHREADED);
        CHECK("RoInitialize", hr);
        initialized = true;

        // 进程已加载本地 Windows App Runtime。只从应用目录及系统组件目录查找依赖。
        using GetId = HRESULT (WINAPI*)(HWND, WindowId*);
        interop = LoadLibraryExW(L"Microsoft.Internal.FrameworkUdk.dll", nullptr,
                                 LOAD_LIBRARY_SEARCH_APPLICATION_DIR | LOAD_LIBRARY_SEARCH_SYSTEM32);
        if (!interop) {
            request.operation = "GetWindowIdFromWindow";
            return HRESULT_FROM_WIN32(GetLastError());
        }
        auto getId = (GetId)GetProcAddress(interop, "Windowing_GetWindowIdFromWindow");
        WindowId id{};
        CHECK("GetWindowIdFromWindow", getId ? getId(request.hwnd, &id) : E_NOINTERFACE);

        Object queues, controllers, options, windows, inputs;
        CHECK("DispatcherQueue", queues.factory(L"Microsoft.UI.Dispatching.DispatcherQueue",
              L"{cd3382ea-a455-5124-b63a-ca40d34ca23c}"));
        CHECK("GetForCurrentThread", queues.call<6>(&queue.ptr));
        if (!queue.ptr) {
            CHECK("DispatcherQueueController", controllers.factory(L"Microsoft.UI.Dispatching.DispatcherQueueController",
                  L"{f18d6145-722b-593d-bcf2-a61e713f0037}"));
            CHECK("CreateOnCurrentThread", controllers.call<7>(&controller.ptr));
            CHECK("DispatcherQueue", controller.call<6>(&queue.ptr));
        }
        CHECK("AppWindowTitleBar", options.factory(L"Microsoft.UI.Windowing.AppWindowTitleBar",
              L"{9e1da52e-8b15-54d6-a886-f7b9f9d930b2}"));
        BYTE supported = 0;
        CHECK("IsCustomizationSupported", options.call<6>(&supported));
        if (!supported) return E_NOTIMPL;
        CHECK("AppWindow", windows.factory(L"Microsoft.UI.Windowing.AppWindow",
              L"{3c315c24-d540-5d72-b518-b226b83627cb}"));
        CHECK("GetFromWindowId", windows.call<9>(id, &window.ptr));
        CHECK("TitleBar", window.call<16>(&bar.ptr));
        CHECK("IAppWindowTitleBar3", bar.query(L"{07146e74-0410-5597-aba7-1af276d2ae07}", theme));
        CHECK("InputNonClientPointerSource", inputs.factory(L"Microsoft.UI.Input.InputNonClientPointerSource",
              L"{7d0b775c-1903-5dc7-bd2f-7a4b31f0cff2}"));
        CHECK("GetForWindowId", inputs.call<6>(id, &input.ptr));
        if (!input.ptr) return E_POINTER;
        CHECK("ExtendsContentIntoTitleBar", bar.call<25>((BYTE)1));
        return S_OK;
    }

    HRESULT layout(Request& request) {
        HWND hwnd = request.hwnd;
        BYTE extended = 0;
        CHECK("ExtendsContentIntoTitleBar", bar.call<24>(&extended));
        if (!extended || (GetWindowLongW(hwnd, GWL_STYLE) & WS_OVERLAPPEDWINDOW) != WS_OVERLAPPEDWINDOW)
            return E_UNEXPECTED;
        const int mode = request.dark ? 3 : 2; // TitleBarTheme.Dark / Light
        if (mode != appliedTheme) {
            CHECK("PreferredTheme", theme.call<7>(mode));
            appliedTheme = mode;
        }
        int height = 0, left = 0, right = 0;
        CHECK("Height", bar.call<28>(&height));
        CHECK("LeftInset", bar.call<35>(&left));
        CHECK("RightInset", bar.call<36>(&right));
        RECT client{};
        int dpi = GetDpiForWindow(hwnd);
        request.operation = "AppWindowTitleBar bounds";
        if (!GetClientRect(hwnd, &client) || dpi <= 0 || height <= 0 || right <= 0) return E_UNEXPECTED;

        // SDK 输入矩形使用客户区物理像素。始终把系统三键所在区域留空。
        const int width = MulDiv(34, dpi, 96);
        const int offset = right + MulDiv(3, dpi, 96);
        RectInt32 gear{client.right - offset - width, 0, width, height};
        if (gear.x <= left) return E_BOUNDS;
        RectInt32 drag{left, 0, gear.x - left, height};
        CHECK("SetRegionRects(Caption)", input.call<10>(Caption, 1u, &drag));
        CHECK("SetRegionRects(Passthrough)", input.call<10>(Passthrough, 1u, &gear));
        request.metrics[0] = dpi;
        request.metrics[1] = height;
        request.metrics[2] = left;
        request.metrics[3] = offset;
        request.metrics[4] = width;
        return S_OK;
    }

    ~TitleBar() {
        input.reset();
        theme.reset();
        bar.reset();
        window.reset();
        queue.reset();
        // 只关闭自己创建的队列。先释放窗口对象，最后配平 COM 初始化。
        if (controller.ptr) {
            Object sync;
            if (SUCCEEDED(controller.query(L"{4c68ee2a-1cb1-5591-a3a2-9b590b8f8b9a}", sync)))
                sync.call<6>(); // ShutdownQueue
            controller.reset();
        }
        if (interop) FreeLibrary(interop);
        if (initialized) RoUninitialize();
    }
};

LRESULT CALLBACK windowProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp, UINT_PTR key, DWORD_PTR data) {
    auto title = reinterpret_cast<TitleBar*>(data);
    if (msg == syncMessage()) {
        auto request = pending.load();
        if (request && request->hwnd == hwnd && wp == (WPARAM)request && SUCCEEDED(request->status))
            request->status = title->layout(*request);
        return 0;
    }
    if (msg == WM_NCDESTROY) {
        RemoveWindowSubclass(hwnd, windowProc, key);
        auto result = DefSubclassProc(hwnd, msg, wp, lp);
        delete title;
        return result;
    }
    return DefSubclassProc(hwnd, msg, wp, lp);
}

// AWT-Windows 与 Swing EDT 属于不同线程。仅初始化时在本进程目标线程临时安装钩子。
LRESULT CALLBACK attachOnOwnerThread(int code, WPARAM wp, LPARAM lp) {
    if (code == HC_ACTION) {
        auto message = reinterpret_cast<CWPSTRUCT*>(lp);
        auto request = pending.load();
        if (request && request->attach && request->hwnd == message->hwnd &&
                message->message == syncMessage() && message->wParam == (WPARAM)request) {
            request->attach = false;
            auto title = new(std::nothrow) TitleBar();
            request->operation = "SetWindowSubclass";
            if (title && SetWindowSubclass(message->hwnd, windowProc, 1, (DWORD_PTR)title)) {
                request->status = title->initialize(*request);
            } else {
                delete title;
                request->status = E_FAIL;
            }
        }
    }
    return CallNextHookEx(nullptr, code, wp, lp);
}
} // namespace

extern "C" JNIEXPORT jintArray JNICALL Java_app_share2image_windows_NativeTitleBar_sync(
        JNIEnv* env, jobject, jlong handle, jboolean attach, jboolean dark) {
    HWND hwnd = GetAncestor((HWND)(intptr_t)handle, GA_ROOT);
    DWORD pid = 0;
    DWORD thread = GetWindowThreadProcessId(hwnd, &pid);
    if (!hwnd || !thread || pid != GetCurrentProcessId() || !syncMessage() ||
            (GetWindowLongPtrW(hwnd, GWL_STYLE) & WS_CHILD)) return nullptr;
    Request request{hwnd, attach != 0, dark != 0};
    Request* empty = nullptr;
    if (!pending.compare_exchange_strong(empty, &request)) return nullptr;
    HHOOK hook = attach ? SetWindowsHookExW(WH_CALLWNDPROC, attachOnOwnerThread, nullptr, thread) : nullptr;
    if (!attach || hook) {
        if (!attach) request.status = S_OK;
        SendMessageW(hwnd, syncMessage(), (WPARAM)&request, 0);
    }
    if (hook) UnhookWindowsHookEx(hook);
    pending.store(nullptr);
    if (FAILED(request.status) || !request.metrics[0]) {
        char reason[160];
        snprintf(reason, sizeof(reason), "%s (0x%08lX)", request.operation, (unsigned long)request.status);
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), reason);
        return nullptr;
    }
    auto array = env->NewIntArray(5);
    if (array) env->SetIntArrayRegion(array, 0, 5, request.metrics);
    return array;
}
