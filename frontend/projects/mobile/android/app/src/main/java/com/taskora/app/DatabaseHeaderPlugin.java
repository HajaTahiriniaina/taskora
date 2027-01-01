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
 * Deux opérations sur le dossier des bases, que le serveur local de Capacitor ne sert pas à la webview :
 * lire les 16 premiers octets d'un fichier, pour prouver qu'il est chiffré (page Réglages), et supprimer
 * une base sans l'ouvrir, ce que le plugin SQLite ne sait pas faire d'une base illisible.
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

    @PluginMethod
    public void remove(PluginCall call) {
        String name = call.getString("name");
        if (name == null || !name.matches("[A-Za-z0-9]+\\.db")) {
            call.reject("Nom refusé");
            return;
        }
        // Efface aussi les journaux (-wal, -shm, -journal).
        getContext().deleteDatabase(name);
        if (getContext().getDatabasePath(name).exists()) {
            call.reject("Suppression impossible");
        } else {
            call.resolve();
        }
    }
}
