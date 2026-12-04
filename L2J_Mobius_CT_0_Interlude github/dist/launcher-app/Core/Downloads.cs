using System;
using System.IO;
using System.Net.Http;
using System.Security.Cryptography;
using System.Threading.Tasks;

namespace LivingWorld.Core;

// Every launcher download goes through here: the file is streamed into a .part file
// inside the install, its size and SHA-256 are checked against the release feed, and
// only then is it moved to its final name. A cut or damaged download never reaches
// the install.
public static class Downloads
{
    private static readonly HttpClient Http = CreateClient();

    private static HttpClient CreateClient()
    {
        var http = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
        http.DefaultRequestHeaders.UserAgent.ParseAdd("LivingWorldLauncher");
        return http;
    }

    public static Task<string> GetStringAsync(string url) => Http.GetStringAsync(url);

    // expectedSha256 empty: the feed gives no hash (a release published before hashes
    // were added). The size is still checked when known, and the caller decides
    // whether that is acceptable.
    public static async Task DownloadVerifiedAsync(string url, string dest, long expectedSize, string expectedSha256, IProgress<double> progress)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(dest)!);
        var part = dest + ".part";
        try { if (File.Exists(part)) File.Delete(part); } catch { /* overwritten below */ }

        string actualSha;
        long readTotal = 0;
        using (var resp = await Http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead))
        {
            resp.EnsureSuccessStatusCode();
            var total = resp.Content.Headers.ContentLength ?? (expectedSize > 0 ? expectedSize : -1L);

            using var sha = SHA256.Create();
            await using var input = await resp.Content.ReadAsStreamAsync();
            await using (var output = File.Create(part))
            {
                var buffer = new byte[81920];
                int n;
                while ((n = await input.ReadAsync(buffer)) > 0)
                {
                    await output.WriteAsync(buffer.AsMemory(0, n));
                    sha.TransformBlock(buffer, 0, n, null, 0);
                    readTotal += n;
                    if (total > 0) progress.Report(Math.Clamp((double)readTotal / total, 0, 1));
                }
            }
            sha.TransformFinalBlock(Array.Empty<byte>(), 0, 0);
            actualSha = Convert.ToHexString(sha.Hash!).ToLowerInvariant();
        }

        if (expectedSize > 0 && readTotal != expectedSize)
        {
            TryDelete(part);
            throw new LauncherException($"The download of {Path.GetFileName(dest)} is incomplete ({readTotal} of {expectedSize} bytes). Nothing was changed. Please try again.");
        }
        if (!string.IsNullOrEmpty(expectedSha256) && !actualSha.Equals(expectedSha256.Trim(), StringComparison.OrdinalIgnoreCase))
        {
            TryDelete(part);
            throw new LauncherException($"The download of {Path.GetFileName(dest)} does not match its published checksum. Nothing was changed. Please try again.");
        }

        if (File.Exists(dest)) File.Delete(dest);
        File.Move(part, dest);
        progress.Report(1);
    }

    public static void TryDelete(string path)
    {
        try { if (File.Exists(path)) File.Delete(path); } catch { /* best effort */ }
    }

    public static void TryDeleteDir(string path)
    {
        try { if (Directory.Exists(path)) Directory.Delete(path, true); } catch { /* best effort */ }
    }
}
