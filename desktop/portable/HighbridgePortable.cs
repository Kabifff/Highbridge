// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge Portable launcher (PortableApps.com Format). Starts App\Highbridge\Highbridge.exe and tells it
// to keep its settings, messages, map tiles and downloads in this folder's Data folder, so nothing is left
// on the PC. Built with the C# compiler that comes with Windows (.NET Framework 4), so it needs nothing else.
using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Text;
using System.Windows.Forms;

[assembly: AssemblyTitle("Highbridge Portable")]
[assembly: AssemblyProduct("Highbridge Portable")]
[assembly: AssemblyCompany("Kabifff & Highbridge contributors")]
[assembly: AssemblyCopyright("GPL-3.0-or-later")]
[assembly: AssemblyVersion("@PACKAGE_VERSION@")]
[assembly: AssemblyFileVersion("@PACKAGE_VERSION@")]

static class HighbridgePortable
{
    [STAThread]
    static int Main(string[] args)
    {
        string root = AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\');
        string exe = Path.Combine(root, @"App\Highbridge\Highbridge.exe");
        if (!File.Exists(exe))
        {
            MessageBox.Show("Highbridge's program files are missing from:\n" + Path.GetDirectoryName(exe) +
                "\n\nInstall Highbridge Portable again from stpaulmesh.com/highbridge.", "Highbridge Portable",
                MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
        Directory.CreateDirectory(Path.Combine(root, @"Data\settings"));
        Directory.CreateDirectory(Path.Combine(root, @"Data\cache"));

        StringBuilder argLine = new StringBuilder();
        foreach (string a in args)
        {
            if (argLine.Length > 0) argLine.Append(' ');
            argLine.Append('"').Append(a.Replace("\"", "\\\"")).Append('"');
        }
        ProcessStartInfo psi = new ProcessStartInfo(exe, argLine.ToString());
        psi.UseShellExecute = false;
        psi.WorkingDirectory = Path.GetDirectoryName(exe);
        psi.EnvironmentVariables["HIGHBRIDGE_PORTABLE_ROOT"] = root;
        try
        {
            using (Process p = Process.Start(psi))
            {
                // Stay open while Highbridge runs, so the PortableApps.com Platform knows it's in use (safe eject).
                p.WaitForExit();
                return p.ExitCode;
            }
        }
        catch (Exception e)
        {
            MessageBox.Show("Highbridge didn't start: " + e.Message, "Highbridge Portable", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }
}
