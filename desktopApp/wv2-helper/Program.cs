// Ported from Metrolist's metro-wv2-helper (GPL-3.0), commit 647341a,
// with the live web-player token harvest from BitChord's SpotifyToken (GPL-3.0).
// Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using Timer = System.Windows.Forms.Timer;

namespace RevibeWv2Helper
{
    internal static class Program
    {
        [STAThread]
        private static void Main()
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new LoginForm());
        }
    }

    internal sealed class LoginForm : Form
    {
        private const string SpotifyOpenUrl = "https://open.spotify.com";
        private const string SpotifyLoginUrl =
            "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F";

        // Hook the real web player before its bundle runs. The page mints its
        // own /api/token response; a token signed outside the page is rejected
        // by Spotify's Pathfinder ("Client/request not allowed").
        private const string TokenHookScript = """
            (function () {
              if (window.__revibeTokenHook) return;
              window.__revibeTokenHook = true;
              window.__revibeToken = null;
              var report = function (text) {
                try {
                  var token = JSON.parse(text);
                  if (token && token.accessToken && token.isAnonymous === false) {
                    window.__revibeToken = token;
                  }
                } catch (e) {}
              };
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function (input, init) {
                  var url = (input && input.url) ? input.url : input;
                  var result = origFetch.apply(this, arguments);
                  if (String(url).indexOf('/api/token') !== -1) {
                    try {
                      result.then(function (response) {
                        response.clone().text().then(report).catch(function () {});
                      }).catch(function () {});
                    } catch (e) {}
                  }
                  return result;
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              XMLHttpRequest.prototype.open = function (method, url) {
                this.__revibeUrl = url;
                return origOpen.apply(this, arguments);
              };
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.send = function () {
                var xhr = this;
                try {
                  xhr.addEventListener('load', function () {
                    if (String(xhr.__revibeUrl).indexOf('/api/token') !== -1) {
                      report(xhr.responseText);
                    }
                  });
                } catch (e) {}
                return origSend.apply(this, arguments);
              };
            })();
            """;

        private const string ClientVersionScript = """
            (function () {
              try {
                var element = document.getElementById('appServerConfig');
                if (!element) return '';
                var config = JSON.parse(atob(element.textContent.trim()));
                return config.clientVersion || '';
              } catch (e) {
                return '';
              }
            })()
            """;

        private readonly WebView2 _webView;
        private readonly Timer _extractionTimer = new() { Interval = 500 };
        private bool _extracting;
        private bool _completed;
        private bool _harvestStarted;
        private string? _userDataFolder;
        private string? _sessionCookie;
        private string? _deviceId;

        public LoginForm()
        {
            Text = "ReVibe - Sign in to Spotify";
            Size = new Size(900, 820);
            StartPosition = FormStartPosition.CenterScreen;

            _webView = new WebView2 { Dock = DockStyle.Fill };
            Controls.Add(_webView);

            Shown += async (_, _) => await InitializeAsync();
        }

        private async Task InitializeAsync()
        {
            try
            {
                _userDataFolder = Path.Combine(Path.GetTempPath(), "Revibe-spotify-login-" + Guid.NewGuid().ToString("N"));
                var env = await CoreWebView2Environment.CreateAsync(null, _userDataFolder);
                var controllerOptions = env.CreateCoreWebView2ControllerOptions();
                controllerOptions.IsInPrivateModeEnabled = true;
                await _webView.EnsureCoreWebView2Async(env, controllerOptions);

                _webView.CoreWebView2.Settings.AreDevToolsEnabled = false;
                _webView.CoreWebView2.Settings.IsStatusBarEnabled = false;
                await _webView.CoreWebView2.AddScriptToExecuteOnDocumentCreatedAsync(TokenHookScript);
                _webView.CoreWebView2.SourceChanged += OnSourceChanged;
                _extractionTimer.Tick += async (_, _) => await ExtractAsync();
                _extractionTimer.Start();
                _webView.CoreWebView2.Navigate(SpotifyLoginUrl);
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine("Revibe Spotify login initialization failed: " + ex.Message);
                Environment.ExitCode = 1;
                Close();
            }
        }

        protected override void OnFormClosed(FormClosedEventArgs e)
        {
            _extractionTimer.Dispose();
            _webView.Dispose();
            if (_userDataFolder != null) TryDeleteDirectory(_userDataFolder);
            base.OnFormClosed(e);
        }

        private static void TryDeleteDirectory(string path)
        {
            for (var attempt = 0; attempt < 5 && Directory.Exists(path); attempt++)
            {
                try
                {
                    Directory.Delete(path, true);
                }
                catch
                {
                    System.Threading.Thread.Sleep(200);
                }
            }
        }

        private async void OnSourceChanged(object? sender, CoreWebView2SourceChangedEventArgs e)
        {
            await ExtractAsync();
        }

        private async Task ExtractAsync()
        {
            if (_completed || _extracting || IsDisposed) return;
            _extracting = true;
            try
            {
                var uri = new Uri(_webView.CoreWebView2.Source);
                if (uri.Scheme != "https" || uri.Host != "open.spotify.com") return;

                if (_harvestStarted)
                {
                    await TryCompleteHarvestAsync();
                    return;
                }

                var cookies = await _webView.CoreWebView2.CookieManager.GetCookiesAsync(SpotifyOpenUrl);
                var sessionCookie = cookies.FirstOrDefault(cookie => cookie.Name == "sp_dc")?.Value;
                if (string.IsNullOrWhiteSpace(sessionCookie)) return;

                _sessionCookie = sessionCookie;
                _deviceId = cookies.FirstOrDefault(cookie => cookie.Name == "sp_t")?.Value;
                _harvestStarted = true;

                // Reload once through the hooked page so a token cached during
                // the login redirect cannot leave us waiting forever.
                _webView.CoreWebView2.Navigate(SpotifyOpenUrl);
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine("Revibe Spotify session extraction failed: " + ex.Message);
            }
            finally
            {
                _extracting = false;
            }
        }

        private async Task TryCompleteHarvestAsync()
        {
            var rawToken = await _webView.CoreWebView2.ExecuteScriptAsync(
                "window.__revibeToken ? JSON.stringify(window.__revibeToken) : ''"
            );
            var tokenJson = DecodeScriptString(rawToken);
            if (string.IsNullOrWhiteSpace(tokenJson)) return;

            string accessToken;
            string? clientId;
            long? expiresAt;
            try
            {
                using var document = JsonDocument.Parse(tokenJson);
                var root = document.RootElement;
                accessToken = root.GetProperty("accessToken").GetString() ?? "";
                clientId = root.TryGetProperty("clientId", out var id) ? id.GetString() : null;
                expiresAt = null;
                if (root.TryGetProperty("accessTokenExpirationTimestampMs", out var expires) &&
                    expires.TryGetInt64(out var value))
                {
                    expiresAt = value;
                }
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine("Revibe Spotify token payload was invalid: " + ex.Message);
                return;
            }
            if (string.IsNullOrWhiteSpace(accessToken)) return;

            var cookies = await _webView.CoreWebView2.CookieManager.GetCookiesAsync(SpotifyOpenUrl);
            var deviceId = cookies.FirstOrDefault(cookie => cookie.Name == "sp_t")?.Value ?? _deviceId;
            var clientVersion = DecodeScriptString(await _webView.CoreWebView2.ExecuteScriptAsync(ClientVersionScript));

            _completed = true;
            WriteResult(
                new
                {
                    spotifyCookie = _sessionCookie,
                    spotifyDeviceId = deviceId,
                    accessToken,
                    accessTokenExpiresAtMs = expiresAt,
                    clientId,
                    clientVersion,
                }
            );
            _webView.CoreWebView2.CookieManager.DeleteAllCookies();
            Close();
        }

        private static string? DecodeScriptString(string? scriptResult)
        {
            if (string.IsNullOrWhiteSpace(scriptResult)) return null;
            try
            {
                using var document = JsonDocument.Parse(scriptResult);
                return document.RootElement.ValueKind == JsonValueKind.String
                    ? document.RootElement.GetString()
                    : document.RootElement.ToString();
            }
            catch
            {
                return null;
            }
        }

        private static void WriteResult<T>(T result)
        {
            var json = JsonSerializer.Serialize(result);
            Console.Out.Write(json);
            Console.Out.Flush();
        }
    }
}
