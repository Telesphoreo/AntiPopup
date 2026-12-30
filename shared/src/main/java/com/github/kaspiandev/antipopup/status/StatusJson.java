package com.github.kaspiandev.antipopup.status;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public final class StatusJson {

    private StatusJson() {}

    public static String addPreventsChatReports(String json) {
        JsonElement parsed = JsonParser.parseString(json);
        if (!parsed.isJsonObject()) return json;
        JsonObject object = parsed.getAsJsonObject();
        object.addProperty("preventsChatReports", true);
        return object.toString();
    }

}
