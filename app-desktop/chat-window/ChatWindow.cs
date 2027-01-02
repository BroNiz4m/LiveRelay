using System;
using System.Drawing;
using System.Windows.Forms;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;
using System.Reflection;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

sealed class ChatWindow : Form {
    readonly WebView2 view = new WebView2();
    readonly Timer poll = new Timer { Interval = 1000 };
    readonly Label note = new Label { Dock = DockStyle.Top, Height = 40, Padding = new Padding(12, 0, 0, 0), TextAlign = ContentAlignment.MiddleLeft, ForeColor = Color.White, BackColor = Color.FromArgb(32, 43, 55) };
    readonly string url, script;
    readonly StreamWriter output = new StreamWriter(Console.OpenStandardOutput(), new UTF8Encoding(false)) { AutoFlush = true };
    int navigation;
    string last;

    [STAThread] static void Main(string[] args) {
        if (args.Length != 1 || !Regex.IsMatch(args[0], @"\A[a-z0-9_.]{1,64}\z")) return;
        Application.EnableVisualStyles();
        Application.Run(new ChatWindow(args[0]));
    }

    ChatWindow(string name) {
        url = "https://www.tiktok.com/@" + name + "/live";
        using (var reader = new StreamReader(Assembly.GetExecutingAssembly().GetManifestResourceStream("read.js")))
            script = reader.ReadToEnd().Replace("__HANDLE__", name);
        Text = "LiveRelay  |  Chat backup  |  @" + name;
        Width = 1160; Height = 760;
        note.Text = "Opening TikTok...";
        view.Dock = DockStyle.Fill;
        Controls.Add(view); Controls.Add(note);
        Shown += Start;
        poll.Tick += Read;
        FormClosed += (s,e) => { poll.Stop(); view.Dispose(); };
    }

    async void Start(object sender, EventArgs e) {
        try {
            var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "LiveRelayChat", "WebView");
            view.CreationProperties = new CoreWebView2CreationProperties { UserDataFolder = dir, IsInPrivateModeEnabled = true };
            await view.EnsureCoreWebView2Async(null);
            var web = view.CoreWebView2;
            web.Settings.IsWebMessageEnabled = false;
            web.Settings.AreHostObjectsAllowed = false;
            web.Settings.IsPasswordAutosaveEnabled = false;
            web.Settings.IsGeneralAutofillEnabled = false;
            web.IsMuted = true;
            web.PermissionRequested += (s,a) => a.State = CoreWebView2PermissionState.Deny;
            web.DownloadStarting += (s,a) => a.Cancel = true;
            web.NewWindowRequested += (s,a) => a.Handled = true;
            web.NavigationStarting += (s,a) => {
                Uri uri;
                if (!Uri.TryCreate(a.Uri, UriKind.Absolute, out uri) || uri.GetLeftPart(UriPartial.Authority) != "https://www.tiktok.com")
                    a.Cancel = true;
                else { navigation++; last = null; }
            };
            web.Navigate(url);
            poll.Start();
            // The parent closes the pipe when recording stops or the application exits.
            await System.Threading.Tasks.Task.Run(() => Console.OpenStandardInput().ReadByte());
            Close();
        } catch (Exception) { if (!IsDisposed) { Environment.ExitCode = 1; Close(); } }
    }

    bool Target() {
        var web = view.CoreWebView2;
        Uri uri;
        return web != null && Uri.TryCreate(web.Source, UriKind.Absolute, out uri)
            && String.Equals(uri.GetLeftPart(UriPartial.Path).TrimEnd('/'), url, StringComparison.OrdinalIgnoreCase);
    }

    async void Read(object sender, EventArgs args) {
        poll.Stop();
        try {
            int page = navigation;
            string result = Target() ? await view.CoreWebView2.ExecuteScriptAsync(script) : "null";
            if (IsDisposed || page != navigation) return;
            if (!Target() || result == null || result.Length > 700000 || !result.StartsWith("[")) result = "null";
            note.Text = result == "null" ? "Waiting for the LIVE chat. Sign in on TikTok if needed. Close this window to stop."
                : "Chat backup  |  Sign in on TikTok for your account view. Keep chat at the latest messages. Closing this window ends the private session.";
            if (result != last) { output.WriteLine(result); last = result; }
        } catch (Exception) { if (!IsDisposed) { Environment.ExitCode = 1; Close(); } }
        finally { if (!IsDisposed) poll.Start(); }
    }
}
