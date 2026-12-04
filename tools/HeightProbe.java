package neptune.verification;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Codec;
import java.nio.file.Files;
import java.nio.file.Path;

// Exact obfuscated class names come from Mojang's 1.21.10 server mappings.
// This standalone probe exercises the real dimension codec, without starting a server.
public class HeightProbe {
    static Codec<?> codec;
    public static void main(String[] args) throws Exception {
        Class<?> shared = Class.forName(args[1]);
        shared.getMethod(args[2]).invoke(null);
        Class.forName("aml").getMethod("a").invoke(null);
        Class<?> dimension=Class.forName("enn");
        codec=(Codec<?>)dimension.getField("h").get(null);
        String template=Files.readString(Path.of(args[0]));
        int tests=0;
        tests += check(template,-64,384,384,true,"vanilla overworld");
        tests += check(template,-2032,4064,4064,true,"maximum legal span");
        tests += check(template,-2032,4080,4080,false,"over maximum height");
        tests += check(template,-2048,4064,4064,false,"below minimum y");
        tests += check(template,2016,16,16,true,"highest legal section");
        tests += check(template,2032,16,16,false,"top beyond maximum y");
        tests += check(template,0,0,0,false,"zero height");
        tests += check(template,0,17,17,false,"unaligned height");
        tests += check(template,1,16,16,false,"unaligned minimum");
        tests += check(template,0,16,17,false,"logical height above height");
        int height=dimension.getField("c").getInt(null);
        int max=dimension.getField("d").getInt(null);
        int min=dimension.getField("e").getInt(null);
        if (height != 4064 || max != 2031 || min != -2032) {
            throw new AssertionError("Unexpected constants");
        }
        System.out.println("PASS: " + tests + " codec boundary cases; height="+height+", min_y="+min+", max_y="+max);
    }
    static int check(String template,int min,int height,int logical,boolean expected,String label) {
        JsonObject json=JsonParser.parseString(template).getAsJsonObject();
        json.addProperty("min_y",min);
        json.addProperty("height",height);
        json.addProperty("logical_height",logical);
        var result=codec.parse(JsonOps.INSTANCE,json);
        boolean accepted=result.result().isPresent();
        if (accepted != expected) {
            throw new AssertionError(label+": "+result);
        }
        System.out.println("PASS: "+label+" (accepted="+accepted+")");
        return 1;
    }
}
