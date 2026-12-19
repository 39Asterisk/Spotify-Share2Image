using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Xml.Linq;

namespace Share2Image.Build
{
    // 仅编辑 jpackage GUI 启动器的 RT_MANIFEST #1。按数据文件读取，不启动目标程序。
    public static class ManifestTool
    {
        static readonly IntPtr Manifest = (IntPtr)24, ProcessId = (IntPtr)1, Invalid = (IntPtr)(-1);
        static readonly XNamespace Package = "http://schemas.microsoft.com/appx/manifest/foundation/windows10";
        static readonly XNamespace Assembly = "urn:schemas-microsoft-com:asm.v3";
        static readonly XNamespace WinRT = "urn:schemas-microsoft-com:winrt.v1";

        // 遵循 Microsoft.WindowsAppSDK.Base 1.8.251216001 的 SelfContained.targets
        // 中 GenerateAppManifestFromAppx 普通目录发布规则，不启用单文件 DLL 重定向。
        static void Register(XElement root, XElement framework)
        {
            var identity = framework.Element(Package + "Identity");
            if ((string)identity?.Attribute("Name") != "Microsoft.WindowsAppRuntime.1.8" ||
                (string)identity.Attribute("ProcessorArchitecture") != "x64")
                throw new InvalidDataException("需要 Windows App Runtime 1.8 x64 Framework 清单。");

            var extensions = framework.Element(Package + "Extensions").Elements(Package + "Extension");
            root.SetAttributeValue(XNamespace.Xmlns + "asmv3", Assembly.NamespaceName);
            root.SetAttributeValue(XNamespace.Xmlns + "winrtv1", WinRT.NamespaceName);
            foreach (var server in extensions.Elements(Package + "InProcessServer"))
            {
                var file = new XElement(Assembly + "file", new XAttribute("name", server.Element(Package + "Path").Value));
                foreach (var type in server.Elements(Package + "ActivatableClass"))
                    file.Add(new XElement(WinRT + "activatableClass",
                        new XAttribute("name", type.Attribute("ActivatableClassId").Value),
                        new XAttribute("threadingModel", "both")));
                AddFile(root, file);
            }
            foreach (var proxy in extensions.Elements(Package + "ProxyStub"))
            {
                var name = proxy.Element(Package + "Path").Value;
                // SDK 排除依赖 Singleton 的推送代理及尚未验证的 Widgets 代理，保留普通类注册。
                if (name == "PushNotificationsLongRunningTask.ProxyStub.dll" || name == "Microsoft.Windows.Widgets.dll")
                    continue;
                var file = new XElement(Assembly + "file", new XAttribute("name", name));
                foreach (var entry in proxy.Elements(Package + "Interface"))
                {
                    if (!file.HasElements)
                        file.Add(new XElement(Assembly + "comClass", new XAttribute("clsid", "{" + proxy.Attribute("ClassId").Value + "}")));
                    file.Add(new XElement(Assembly + "comInterfaceProxyStub",
                        new XAttribute("name", entry.Attribute("Name").Value),
                        new XAttribute("iid", "{" + entry.Attribute("InterfaceId").Value + "}")));
                }
                AddFile(root, file);
            }
            var names = root.Descendants(WinRT + "activatableClass").Select(e => (string)e.Attribute("name")).ToHashSet();
            if (!names.IsSupersetOf(new[] { "Microsoft.UI.Windowing.AppWindow", "Microsoft.UI.Windowing.AppWindowTitleBar",
                "Microsoft.UI.Dispatching.DispatcherQueue", "Microsoft.UI.Dispatching.DispatcherQueueController",
                "Microsoft.UI.Input.InputNonClientPointerSource" }))
                throw new InvalidDataException("Framework 清单缺少原生标题栏依赖的 WinRT 类。");
        }

        // 重复构建允许相同注册，拒绝在已有清单中悄悄覆盖同名文件的不同注册。
        static void AddFile(XElement root, XElement file)
        {
            var existing = root.Elements(file.Name).SingleOrDefault(e =>
                string.Equals((string)e.Attribute("name"), (string)file.Attribute("name"), StringComparison.OrdinalIgnoreCase));
            if (existing == null) root.Add(file);
            else if (!XNode.DeepEquals(existing, file)) throw new InvalidDataException("启动器包含冲突的 DLL 注册。");
        }

        // 使用原资源语言写回，避免 Windows 按当前 UI 语言选到一份没有注册表项的旧清单。
        static byte[] Read(string path, out ushort language)
        {
            var module = LoadLibraryExW(path, IntPtr.Zero, 0x02); // LOAD_LIBRARY_AS_DATAFILE
            if (module == IntPtr.Zero) throw new Win32Exception();
            try
            {
                var languages = new List<ushort>();
                if (!EnumResourceLanguagesW(module, Manifest, ProcessId, (h,t,n,l,p) => { languages.Add(l); return true; }, IntPtr.Zero))
                    throw new Win32Exception();
                language = languages.Single();
                var resource = FindResourceExW(module, Manifest, ProcessId, language);
                if (resource == IntPtr.Zero) throw new Win32Exception();
                var bytes = new byte[SizeofResource(module, resource)];
                var data = LockResource(LoadResource(module, resource));
                if (data == IntPtr.Zero || bytes.Length == 0) throw new InvalidDataException("无法读取启动器清单。");
                Marshal.Copy(data, bytes, 0, bytes.Length);
                return bytes;
            }
            finally { FreeLibrary(module); }
        }

        // 验证副本的资源字节、语言和系统并行程序集激活上下文后，再原子替换构建目录内的启动器。
        public static void Merge(string exe, string frameworkManifest)
        {
            var original = Read(exe, out ushort language);
            var document = XDocument.Load(new MemoryStream(original));
            Register(document.Root, XDocument.Load(frameworkManifest).Root);
            using var output = new MemoryStream();
            document.Save(output, SaveOptions.DisableFormatting);
            var bytes = output.ToArray();
            var copy = exe + "." + Guid.NewGuid().ToString("N") + ".tmp";
            var attributes = File.GetAttributes(exe);
            var writable = attributes & ~FileAttributes.ReadOnly;
            File.Copy(exe, copy);
            try
            {
                // 部分 jpackage 版本生成只读 EXE，保留输入文件的原始属性。
                File.SetAttributes(copy, writable);
                var update = BeginUpdateResourceW(copy, false);
                if (update == IntPtr.Zero) throw new Win32Exception();
                if (!UpdateResourceW(update, Manifest, ProcessId, language, bytes, bytes.Length))
                {
                    var error = new Win32Exception();
                    EndUpdateResourceW(update, true);
                    throw error;
                }
                if (!EndUpdateResourceW(update, false)) throw new Win32Exception();
                if (!Read(copy, out ushort written).SequenceEqual(bytes) || written != language)
                    throw new InvalidDataException("启动器的清单资源回读不一致。");
                var context = new ActCtx { size = Marshal.SizeOf<ActCtx>(), flags = 8, source = copy, resource = ProcessId };
                var activation = CreateActCtxW(ref context);
                if (activation == Invalid) throw new Win32Exception();
                ReleaseActCtx(activation);
                if (attributes != writable) File.SetAttributes(exe, writable);
                try { File.Move(copy, exe, true); }
                finally { File.SetAttributes(exe, attributes); }
            }
            finally { if (File.Exists(copy)) File.Delete(copy); }
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct ActCtx
        {
            public int size, flags;
            public string source;
            public ushort architecture, language;
            public IntPtr directory, resource, application, module;
        }
        delegate bool LanguageCallback(IntPtr module, IntPtr type, IntPtr name, ushort language, IntPtr data);
        const string Kernel = "kernel32.dll";
        [DllImport(Kernel, SetLastError = true, CharSet = CharSet.Unicode)] static extern IntPtr LoadLibraryExW(string file, IntPtr reserved, int flags);
        [DllImport(Kernel)] static extern bool FreeLibrary(IntPtr module);
        [DllImport(Kernel, SetLastError = true)] static extern bool EnumResourceLanguagesW(IntPtr module, IntPtr type, IntPtr name, LanguageCallback callback, IntPtr data);
        [DllImport(Kernel, SetLastError = true)] static extern IntPtr FindResourceExW(IntPtr module, IntPtr type, IntPtr name, ushort language);
        [DllImport(Kernel)] static extern int SizeofResource(IntPtr module, IntPtr resource);
        [DllImport(Kernel)] static extern IntPtr LoadResource(IntPtr module, IntPtr resource);
        [DllImport(Kernel)] static extern IntPtr LockResource(IntPtr resource);
        [DllImport(Kernel, SetLastError = true, CharSet = CharSet.Unicode)] static extern IntPtr BeginUpdateResourceW(string file, bool delete);
        [DllImport(Kernel, SetLastError = true)] static extern bool UpdateResourceW(IntPtr update, IntPtr type, IntPtr name, ushort language, byte[] bytes, int size);
        [DllImport(Kernel, SetLastError = true)] static extern bool EndUpdateResourceW(IntPtr update, bool discard);
        [DllImport(Kernel, SetLastError = true)] static extern IntPtr CreateActCtxW(ref ActCtx context);
        [DllImport(Kernel)] static extern void ReleaseActCtx(IntPtr context);
    }
}
