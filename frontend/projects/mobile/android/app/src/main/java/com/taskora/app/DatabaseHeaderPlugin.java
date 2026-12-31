package com.taskora.app;

import android.util.Base64;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Lit les 16 premiers octets d'un fichier du dossier des bases, pour prouver qu'il est chiffré
 * (page de contrôle du lot 0). Le serveur local de Capacitor ne sert pas ce dossier à la webview.
 */
@CapacitorPlugin(name = "DatabaseHeader")
public class DatabaseHeaderPlugin extends Plugin {

    private static final int HEADER_LENGTH = 16;

    @PluginMethod
    public void read(PluginCall call) {
        String url = call.getString("url");
        if (url == null || !url.startsWith("file://")) {
            call.reject("Chemin refusé");
            return;
        }
        try {
            File databases = getContext().getDatabasePath("x").getParentFile().getCanonicalFile();
            File file = new File(url.substring("file://".length())).getCanonicalFile();
            if (!databases.equals(file.getParentFile())) {
                call.reject("Chemin refusé");
                return;
            }
            byte[] header = new byte[HEADER_LENGTH];
            int length = 0;
            try (InputStream stream = new FileInputStream(file)) {
                int count;
                while (length < HEADER_LENGTH && (count = stream.read(header, length, HEADER_LENGTH - length)) != -1) {
                    length += count;
                }
            }
            JSObject result = new JSObject();
            result.put("data", Base64.encodeToString(header, 0, length, Base64.NO_WRAP));
            call.resolve(result);
        } catch (IOException e) {
            call.reject("Lecture impossible");
        }
    }
}
