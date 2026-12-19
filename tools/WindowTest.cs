using System;
using System.Diagnostics;
using System.Runtime.InteropServices;

// 只访问测试副本的主窗口。尺寸与命中区均从 Win32 读取，不依赖程序内部状态。
public sealed class ShareImageWindowTest {
    [StructLayout(LayoutKind.Sequential)] public struct Rect { public int Left, Top, Right, Bottom; }
    [StructLayout(LayoutKind.Sequential)] struct Point { public int X, Y; }
    [DllImport("user32.dll")] public static extern IntPtr SetThreadDpiAwarenessContext(IntPtr mode);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out int pid);
    [DllImport("user32.dll")] static extern int GetWindowLongW(IntPtr h, int index);
    [DllImport("user32.dll")] static extern int GetDpiForWindow(IntPtr h);
    [DllImport("user32.dll")] static extern bool IsZoomed(IntPtr h);
    [DllImport("user32.dll")] static extern bool IsIconic(IntPtr h);
    [DllImport("user32.dll")] static extern bool GetClientRect(IntPtr h, out Rect r);
    [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out Rect r);
    [DllImport("user32.dll")] static extern bool ClientToScreen(IntPtr h, ref Point p);
    [DllImport("user32.dll")] static extern bool PrintWindow(IntPtr h, IntPtr dc, uint flags);
    [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr h, IntPtr after, int x, int y, int w, int height, uint flags);
    [DllImport("user32.dll")] static extern bool PostMessageW(IntPtr h, uint msg, IntPtr w, IntPtr l);
    [DllImport("user32.dll")] static extern IntPtr SendMessageTimeoutW(IntPtr h, uint msg, IntPtr w,
        IntPtr l, uint flags, uint timeout, out IntPtr result);

    readonly IntPtr hwnd;
    readonly int owner;
    public ShareImageWindowTest(IntPtr hwnd, int owner) { this.hwnd = hwnd; this.owner = owner; }

    // 每次操作前检查句柄，防止原窗口关闭后其他程序复用它。
    void CheckOwner() {
        if (GetWindowThreadProcessId(hwnd, out int pid) == 0 || pid != owner)
            throw new InvalidOperationException("测试窗口已关闭或所属进程已更改。");
    }

    // 每次从真正持有窗口的进程重新枚举模块，避免读取启动器或复用上次检查的模块缓存。
    public string[] LoadedModules() {
        CheckOwner();
        using (Process app = Process.GetProcessById(owner)) {
            ProcessModuleCollection modules = app.Modules;
            var paths = new string[modules.Count];
            for (int i = 0; i < modules.Count; i++) paths[i] = modules[i].FileName;
            CheckOwner();
            return paths;
        }
    }

    public void Command(int command) {
        CheckOwner();
        if (!PostMessageW(hwnd, 0x112, (IntPtr)command, IntPtr.Zero)) throw new Exception("无法发送 WM_SYSCOMMAND。");
    }

    public void Narrow() {
        CheckOwner();
        int dpi = GetDpiForWindow(hwnd);
        // SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE
        if (dpi == 0 || !SetWindowPos(hwnd, IntPtr.Zero, 0, 0, 540*dpi/96, 640*dpi/96, 0x16))
            throw new Exception("无法缩小测试窗口。");
    }

    public Rect Bounds() {
        CheckOwner();
        if (!GetWindowRect(hwnd, out Rect r)) throw new Exception("无法取得窗口边界。");
        return r;
    }

    public void Capture(IntPtr dc) {
        CheckOwner();
        if (!PrintWindow(hwnd, dc, 2)) throw new Exception("PrintWindow 失败。");
    }

    // 使用屏幕坐标发送 WM_NCHITTEST，保留副屏的负坐标；被测程序卡住时及时退出。
    int Hit(int x, int y) {
        CheckOwner();
        IntPtr point = (IntPtr)((x & 0xffff) | (y << 16));
        if (SendMessageTimeoutW(hwnd, 0x84, IntPtr.Zero, point, 0x23, 1500, out IntPtr hit) == IntPtr.Zero)
            throw new Exception("标题栏命中测试超时或窗口已关闭。");
        return hit.ToInt32();
    }

    public string Inspect(bool maximized, bool minimized, bool narrow) {
        CheckOwner();
        const int WS_OVERLAPPEDWINDOW = 0x00CF0000;
        if ((GetWindowLongW(hwnd, -16) & WS_OVERLAPPEDWINDOW) != WS_OVERLAPPEDWINDOW)
            throw new Exception("缺少 WS_OVERLAPPEDWINDOW 窗口样式。");
        if (IsIconic(hwnd) != minimized || IsZoomed(hwnd) != maximized) throw new Exception("窗口状态不符。");
        if (minimized) return "已最小化";
        int dpi = GetDpiForWindow(hwnd);
        Point origin = default;
        if (dpi <= 0 || !GetClientRect(hwnd, out Rect client) || !ClientToScreen(hwnd, ref origin))
            throw new Exception("无法读取客户区或 DPI。");
        int Pixels(int dip) => (dip*dpi + 48)/96;
        if (narrow && client.Right >= Pixels(710)) throw new Exception("窗口未进入窄屏布局。");

        // 从右向左扫描标题栏中线，避开上边框和左侧图标，忽略按钮间不足 6 DIP 的缝隙。
        int[] expected = { 20, 9, 8, 1, 2 }; // 关闭、最大化或还原、最小化、齿轮、拖动区
        int stage = 0, gear = 0, y = origin.Y + Pixels(16);
        int x = client.Right - Pixels(8), left = Math.Max(Pixels(56), client.Right - Pixels(320));
        while (x > left) {
            int start = x, code = Hit(origin.X + x, y);
            while (--x > left && Hit(origin.X + x, y) == code) { }
            int width = start - x;
            if (width < Pixels(6)) continue;
            if (code != expected[stage])
                throw new Exception($"标题栏命中值应为 {expected[stage]}，实际为 {code}，区间宽 {width}px。");
            if (code == 1) {
                gear = width;
                if (gear < Pixels(30) || gear > Pixels(38)) throw new Exception($"齿轮命中区宽度异常 {gear}px。");
            }
            if (code == 2 && width < Pixels(48)) throw new Exception("可拖动区域过窄。");
            if (++stage == expected.Length)
                return $"DPI {dpi}，客户区 {client.Right} × {client.Bottom}，从右到左 20 9 8 1 2，齿轮 {gear}px";
        }
        throw new Exception("标题栏缺少预期命中区域。");
    }
}
