package com.mahzen.test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import org.json.JSONObject;

/** Invokes the signed APK's LAN transport inside a disposable emulator. */
public final class LanProbe {
    public static void main(String[] args) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        JSONObject req = new JSONObject(reader.readLine());
        Class<?> transport = Class.forName("com.mahzen.app.LanSync");
        Method send = transport.getMethod("http", String.class, String.class, String.class, int.class, String.class);
        System.out.println(send.invoke(null, req.getString("method"), req.getString("url"),
                req.optString("body"), req.getInt("ms"), req.getString("key")));
    }
}
