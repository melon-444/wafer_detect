package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.Library.DarkSettings;
import nu.pattern.OpenCV;
import org.junit.jupiter.api.Test;
import java.awt.Rectangle;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DarkSampleTest {
    @Test void verifiedCropsFrom00181() throws Exception {
        Path image=Path.of("data/正面成像原始图/00181_0_0.bmp");
        assumeTrue(Files.isRegularFile(image),"Local wafer dataset is optional");
        OpenCV.loadLocally();
        var gray=Detector.gray(Detector.read(image));
        // Manually verified source coordinates. IDs refer to the original 992-site inspection.
        int[][] missing={{182,4699,652},{480,3710,1887},{976,3709,3864},{780,2902,3123},{691,683,2877}};
        int[][] broken={{9,685,158},{194,619,901},{310,5060,1147},{390,1425,1643},{470,2904,1889},
                {626,438,2631},{628,618,2630},{751,503,3123},{774,2410,3124},{859,4318,3372},
                {939,681,3866},{983,4318,3866}};
        try {
            for (var group:new int[][][]{missing,broken}) for (var example:group) {
                var roi=new Rectangle(example[1],example[2],41,67);
                var decision=DarkCheck.evaluate(gray,roi,new DarkSettings(),85);
                assertEquals(group==broken,decision.broken(),"#"+example[0]+" "+decision.summary());
            }
        } finally { gray.release(); }
    }
}
