import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import javax.imageio.ImageIO;

public class AtlasStatistics {
    public static void main(String[] args) throws Exception {
        BufferedImage image = ImageIO.read(Path.of(args[0]).toFile());
        int width = image.getWidth();
        int height = image.getHeight();
        int[] labels = new int[width * height];
        int[] queue = new int[labels.length];
        for (int index = 0; index < labels.length; index++) {
            int rgb = image.getRGB(index % width, index / width);
            labels[index] = ((rgb >> 8) & 255) > (rgb & 255) ? -1 : 0;
        }
        var sizes = new ArrayList<Integer>();
        int id = 0;
        for (int start = 0; start < labels.length; start++) {
            if (labels[start] != -1) {
                continue;
            }
            id++;
            int head = 0;
            int tail = 1;
            queue[0] = start;
            labels[start] = id;
            while (head < tail) {
                int position = queue[head++];
                int x = position % width;
                int z = position / width;
                for (int neighbor : new int[]{x > 0 ? position - 1 : -1, x + 1 < width ? position + 1 : -1,
                    z > 0 ? position - width : -1, z + 1 < height ? position + width : -1}) {
                    if (neighbor >= 0 && labels[neighbor] == -1) {
                        labels[neighbor] = id;
                        queue[tail++] = neighbor;
                    }
                }
            }
            sizes.add(tail);
        }
        int[] sorted = sizes.stream().mapToInt(Integer::intValue).sorted().toArray();
        int major = 0;
        for (int size : sorted) {
            if (size >= width * height / 100) {
                major++;
            }
        }
        int longest = 0;
        for (int z = 0; z < height; z++) {
            int previousLand = 0;
            int oceanRun = 0;
            for (int x = 0; x < width; x++) {
                int label = labels[z * width + x];
                if (label == 0) {
                    oceanRun++;
                } else {
                    if (previousLand != 0 && previousLand != label) {
                        longest = Math.max(longest, oceanRun);
                    }
                    previousLand = label;
                    oceanRun = 0;
                }
            }
        }
        System.out.println("{\"majorConnectedLandmasses\":" + major + ",\"landComponentPixelsAscending\":"
            + Arrays.toString(sorted) + ",\"largestHorizontalOceanGapBetweenDistinctLandmassesBlocks\":"
            + (longest * 250000L / width) + ",\"method\":\"four-neighbor connectivity of exported 1024-pixel elevation palette; major >=1% of map\"}");
        if (major != 5 || longest * 250000L / width < 20000) {
            throw new AssertionError("Default continent connectivity or intercontinental ocean-scale regression");
        }
    }
}
