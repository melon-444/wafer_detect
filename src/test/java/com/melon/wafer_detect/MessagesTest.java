package com.melon.wafer_detect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.melon.wafer_detect.i18n.Messages;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.GroupPlan;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class MessagesTest {
    private JsonObject catalog(String code)throws Exception {
        try (var src=getClass().getResourceAsStream("/i18n/"+code+".json")) {
            assertNotNull(src);
            return JsonParser.parseReader(new InputStreamReader(src,StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
    @Test void catalogsAndLiveEnums()throws Exception {
        String previous=Messages.active();
        try {
            assertEquals(catalog("zh_cn").keySet(),catalog("en_us").keySet());
            Messages.select("zh_cn");
            assertEquals("断裂",Library.Type.BROKEN.label());
            Messages.select("en_us");
            assertEquals("Broken",Library.Type.BROKEN.label());
            assertEquals("Global lattice",GroupPlan.Mode.GLOBAL.toString());
            assertEquals("Wafer map",Messages.tr("Workbench.wafer_map"));
            Messages.codes().forEach(code->assertFalse(Messages.name(code).isBlank()));
        } finally { Messages.select(previous); }
    }
}
