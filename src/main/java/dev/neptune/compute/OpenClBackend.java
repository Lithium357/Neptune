package dev.neptune.compute;

import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.geography.GeoField;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opencl.CL;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opencl.CL10.*;

public final class OpenClBackend implements ComputeBackend {
    public record Device(int index, long handle, String name, String vendor, String version,
                         String driver, long globalBytes, long maxAllocationBytes, boolean compilerAvailable) {
    }

    private final Device device;
    private final long budget;
    private long context;
    private long queue;
    private long program;
    private long kernel;
    private long geographyKernel;
    private long climateKernel;
    private long thermalKernel;
    private long geologyKernel;
    private long glacialKernel;

    public static List<Device> devices() {
        // CL initializes lazily through LWJGL's function provider.
        CL.getFunctionProvider();
        List<Device> result = new ArrayList<>();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer count = stack.mallocInt(1);
            int status = clGetPlatformIDs(null, count);
            if (status == -1001) {
                return List.of();
            }
            check(status, "platform count");
            PointerBuffer platforms = stack.mallocPointer(count.get(0));
            check(clGetPlatformIDs(platforms, (IntBuffer) null), "platform enumeration");
            for (int platformIndex = 0; platformIndex < platforms.capacity(); platformIndex++) {
                long platform = platforms.get(platformIndex);
                status = clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, null, count);
                if (status == CL_DEVICE_NOT_FOUND) {
                    continue;
                }
                check(status, "GPU count");
                PointerBuffer ids = stack.mallocPointer(count.get(0));
                check(clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, ids, (IntBuffer) null), "GPU enumeration");
                for (int index = 0; index < ids.capacity(); index++) {
                    long id = ids.get(index);
                    result.add(new Device(result.size(), id, stringInfo(id, CL_DEVICE_NAME),
                        stringInfo(id, CL_DEVICE_VENDOR), stringInfo(id, CL_DEVICE_VERSION),
                        stringInfo(id, CL_DRIVER_VERSION), longInfo(id, CL_DEVICE_GLOBAL_MEM_SIZE),
                        longInfo(id, CL_DEVICE_MAX_MEM_ALLOC_SIZE), intInfo(id, CL_DEVICE_COMPILER_AVAILABLE) != 0));
                }
            }
        }
        return List.copyOf(result);
    }

    public OpenClBackend(ComputeOptions options) {
        List<Device> devices = devices();
        if (options.deviceIndex() >= devices.size()) {
            throw new IllegalStateException("Requested GPU " + options.deviceIndex() + "; found " + devices.size());
        }
        device = devices.get(options.deviceIndex());
        if (!device.compilerAvailable()) {
            throw new IllegalStateException("OpenCL compiler unavailable on " + device.name());
        }
        budget = Math.min(options.memoryBudgetBytes(), device.globalBytes() / 8);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer error = stack.mallocInt(1);
            context = clCreateContext(null, stack.pointers(device.handle()), null, 0, error);
            check(error.get(0), "context");
            queue = clCreateCommandQueue(context, device.handle(), CL_QUEUE_PROFILING_ENABLE, error);
            check(error.get(0), "queue");
            String source;
            try (var input = OpenClBackend.class.getResourceAsStream("/neptune/kernels/coordinate_hash.cl")) {
                if (input == null) {
                    throw new IllegalStateException("Missing coordinate_hash.cl resource");
                }
                source = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                try (var geographicSource = OpenClBackend.class.getResourceAsStream("/neptune/kernels/geography.cl")) {
                    if (geographicSource == null) {
                        throw new IllegalStateException("Missing geography.cl resource");
                    }
                    source += "\n#define GEO_HEADER " + GeographicPlan.HEADER + "\n#define GEO_FIELDS " + GeoField.COUNT
                        + "\n" + new String(geographicSource.readAllBytes(), StandardCharsets.UTF_8);
                }
                try (var climateSource = OpenClBackend.class.getResourceAsStream("/neptune/kernels/climate.cl")) {
                    if (climateSource == null) {
                        throw new IllegalStateException("Missing climate.cl resource");
                    }
                    source += "\n" + new String(climateSource.readAllBytes(), StandardCharsets.UTF_8);
                }
                try (var thermalSource = OpenClBackend.class.getResourceAsStream("/neptune/kernels/thermal_erosion.cl")) {
                    if (thermalSource == null) {
                        throw new IllegalStateException("Missing thermal_erosion.cl resource");
                    }
                    source += "\n" + new String(thermalSource.readAllBytes(), StandardCharsets.UTF_8);
                }
                for (var material : dev.neptune.geology.GeologicalMaterial.values()) {
                    source += "\n#define GEOLOGY_" + material.name() + " " + material.ordinal();
                }
                try (var geologicalSource = OpenClBackend.class.getResourceAsStream("/neptune/kernels/geology.cl")) {
                    if (geologicalSource == null) { throw new IllegalStateException("Missing geology.cl resource"); }
                    source += "\n" + new String(geologicalSource.readAllBytes(), StandardCharsets.UTF_8);
                }
                try (var glacialSource = OpenClBackend.class.getResourceAsStream("/neptune/kernels/glacial_terrain.cl")) {
                    if (glacialSource == null) { throw new IllegalStateException("Missing glacial_terrain.cl resource"); }
                    source += "\n" + new String(glacialSource.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException exception) {
                throw new IllegalStateException("Unable to read OpenCL kernel", exception);
            }
            program = clCreateProgramWithSource(context, source, error);
            check(error.get(0), "program");
            int status = clBuildProgram(program, device.handle(), "-cl-std=CL1.2", null, 0);
            if (status != CL_SUCCESS) {
                PointerBuffer size = stack.mallocPointer(1);
                check(clGetProgramBuildInfo(program, device.handle(), CL_PROGRAM_BUILD_LOG, (java.nio.ByteBuffer) null, size), "build log size");
                var log = stack.malloc(Math.toIntExact(size.get(0)));
                check(clGetProgramBuildInfo(program, device.handle(), CL_PROGRAM_BUILD_LOG, log, null), "build log");
                throw new IllegalStateException("OpenCL build error " + status + ": " + MemoryUtil.memUTF8(MemoryUtil.memAddress(log)));
            }
            kernel = clCreateKernel(program, "coordinate_hash", error);
            check(error.get(0), "kernel");
            geographyKernel = clCreateKernel(program, "geographic_grid", error);
            check(error.get(0), "geographic kernel");
            climateKernel = clCreateKernel(program, "climate_rows", error);
            check(error.get(0), "climate kernel");
            thermalKernel = clCreateKernel(program, "thermal_pass", error);
            check(error.get(0), "thermal kernel");
            geologyKernel = clCreateKernel(program, "geology_volume", error);
            check(error.get(0), "geological kernel");
            glacialKernel = clCreateKernel(program, "glacial_terrain", error);
            check(error.get(0), "glacial terrain kernel");
        } catch (RuntimeException | LinkageError failure) {
            close();
            throw failure;
        }
    }

    public Device device() {
        return device;
    }

    @Override
    public String name() {
        return "OpenCL: " + device.name();
    }

    @Override
    public synchronized ComputeResult hash(int[] coordinates, int seed) {
        return execute(kernel, coordinates, new int[]{seed}, coordinates.length);
    }

    @Override
    public synchronized ComputeResult geography(GeographicPlan plan, GridRequest request) {
        return execute(geographyKernel, plan.packed(), new int[]{request.originX(), request.originZ(),
            request.spacing(), request.width(), plan.settings().cubic() ? 1 : 0}, request.outputElements());
    }

    private ComputeResult execute(long activeKernel, int[] inputValues, int[] arguments, int outputElements) {
        if (context == 0) {
            throw new IllegalStateException("OpenCL backend is closed");
        }
        long inputBytes = Math.multiplyExact((long) inputValues.length, Integer.BYTES);
        long outputBytes = Math.multiplyExact((long) outputElements, Integer.BYTES);
        if (inputBytes + outputBytes > budget || Math.max(inputBytes, outputBytes) > device.maxAllocationBytes()) {
            throw new IllegalArgumentException("Batch exceeds OpenCL memory budget");
        }
        if (outputElements == 0) {
            return new ComputeResult(new int[0], 0, 0, 0, 0, 0);
        }
        long start = System.nanoTime();
        IntBuffer input = MemoryUtil.memAllocInt(inputValues.length);
        IntBuffer output = null;
        long inputBuffer = 0;
        long outputBuffer = 0;
        long upload = 0;
        long execution = 0;
        long download = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            output = MemoryUtil.memAllocInt(outputElements);
            input.put(inputValues).flip();
            IntBuffer error = stack.mallocInt(1);
            inputBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY, inputBytes, error);
            check(error.get(0), "input buffer");
            outputBuffer = clCreateBuffer(context, CL_MEM_WRITE_ONLY, outputBytes, error);
            check(error.get(0), "output buffer");
            PointerBuffer event = stack.mallocPointer(1);
            check(clEnqueueWriteBuffer(queue, inputBuffer, true, 0, input, null, event), "upload");
            upload = event.get(0);
            check(clSetKernelArg1p(activeKernel, 0, inputBuffer), "input argument");
            check(clSetKernelArg1p(activeKernel, 1, outputBuffer), "output argument");
            for (int index = 0; index < arguments.length; index++) {
                check(clSetKernelArg1i(activeKernel, 2 + index, arguments[index]), "scalar argument");
            }
            long workItems = activeKernel == geographyKernel ? outputElements / GeoField.COUNT
                : activeKernel == climateKernel ? outputElements / (2L * arguments[0])
                : activeKernel == glacialKernel ? outputElements / 8L : outputElements;
            check(clEnqueueNDRangeKernel(queue, activeKernel, 1, null, stack.pointers(workItems), null, null, event), "dispatch");
            execution = event.get(0);
            check(clEnqueueReadBuffer(queue, outputBuffer, true, 0, output, null, event), "download");
            download = event.get(0);
            int[] values = new int[outputElements];
            output.get(values);
            return new ComputeResult(values, (System.nanoTime() - start) / 1e6,
                eventMilliseconds(upload), eventMilliseconds(execution), eventMilliseconds(download), inputBytes + outputBytes);
        } finally {
            if (queue != 0) {
                clFinish(queue);
            }
            if (upload != 0) {
                clReleaseEvent(upload);
            }
            if (execution != 0) {
                clReleaseEvent(execution);
            }
            if (download != 0) {
                clReleaseEvent(download);
            }
            if (outputBuffer != 0) {
                clReleaseMemObject(outputBuffer);
            }
            if (inputBuffer != 0) {
                clReleaseMemObject(inputBuffer);
            }
            MemoryUtil.memFree(output);
            MemoryUtil.memFree(input);
        }
    }

    @Override
    public synchronized void close() {
        if (glacialKernel != 0) {
            clReleaseKernel(glacialKernel);
            glacialKernel = 0;
        }
        if (geologyKernel != 0) {
            clReleaseKernel(geologyKernel);
            geologyKernel = 0;
        }
        if (thermalKernel != 0) {
            clReleaseKernel(thermalKernel);
            thermalKernel = 0;
        }
        if (climateKernel != 0) {
            clReleaseKernel(climateKernel);
            climateKernel = 0;
        }
        if (geographyKernel != 0) {
            clReleaseKernel(geographyKernel);
            geographyKernel = 0;
        }
        if (kernel != 0) {
            clReleaseKernel(kernel);
            kernel = 0;
        }
        if (program != 0) {
            clReleaseProgram(program);
            program = 0;
        }
        if (queue != 0) {
            clReleaseCommandQueue(queue);
            queue = 0;
        }
        if (context != 0) {
            clReleaseContext(context);
            context = 0;
        }
    }

    @Override
    public synchronized ComputeResult climate(dev.neptune.climate.ClimateRequest request) {
        return execute(climateKernel, request.elevations(), new int[]{request.width(), request.originX(),
            request.originZ(), request.spacing(), request.worldLength(), request.seaLevel(),
            (int) request.seed(), (int) (request.seed() >>> 32)}, request.cells() * 2);
    }

    @Override
    public synchronized ComputeResult geology(dev.neptune.geology.GeologyRequest request) {
        long start = System.nanoTime();
        int[] prepared = dev.neptune.geology.GeologyReference.preparedColumns(request);
        var grid = request.grid();
        var settings = request.settings();
        var result = execute(geologyKernel, prepared, new int[]{grid.originX(), grid.originZ(), grid.spacing(), grid.width(),
            request.columnCount(), request.verticalOrigin(), request.verticalSpacing(), request.surfaceRelative() ? 1 : 0,
            settings.minY(), settings.maximumY(), settings.seaLevel(), (int) settings.seed(), (int) (settings.seed() >>> 32)}, request.outputElements());
        return new ComputeResult(result.values(), (System.nanoTime() - start) / 1e6, result.uploadMilliseconds(),
            result.kernelMilliseconds(), result.downloadMilliseconds(), result.deviceBytes());
    }

    @Override
    public synchronized ComputeResult glacial(dev.neptune.glaciation.GlacialRequest request) {
        var grid = request.grid();
        return execute(glacialKernel, request.packed(), new int[]{grid.originX(), grid.originZ(), grid.spacing(), grid.width(),
            request.cells(), request.curveCount(), request.settings().minY(), request.settings().maximumY()}, request.outputElements());
    }

    @Override
    public synchronized ComputeResult thermal(dev.neptune.erosion.ErosionRequest request) {
        if (context == 0) {
            throw new IllegalStateException("OpenCL backend is closed");
        }
        if (request.iterations() == 0) {
            return new ComputeResult(request.elevations(), 0, 0, 0, 0, 0);
        }
        long bufferBytes = request.cells() * 2L * Integer.BYTES;
        if (bufferBytes * 2 > budget || bufferBytes > device.maxAllocationBytes()) {
            throw new IllegalArgumentException("Thermal batch exceeds OpenCL memory budget");
        }
        long start = System.nanoTime();
        IntBuffer input = MemoryUtil.memAllocInt(request.cells() * 2);
        IntBuffer output = null;
        long firstBuffer = 0;
        long secondBuffer = 0;
        long upload = 0;
        long download = 0;
        long[] executionEvents = new long[request.iterations()];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            input.put(request.packed()).flip();
            output = MemoryUtil.memAllocInt(request.cells() * 2);
            IntBuffer error = stack.mallocInt(1);
            firstBuffer = clCreateBuffer(context, CL_MEM_READ_WRITE, bufferBytes, error);
            check(error.get(0), "thermal first buffer");
            secondBuffer = clCreateBuffer(context, CL_MEM_READ_WRITE, bufferBytes, error);
            check(error.get(0), "thermal second buffer");
            PointerBuffer event = stack.mallocPointer(1);
            check(clEnqueueWriteBuffer(queue, firstBuffer, true, 0, input, null, event), "thermal upload");
            upload = event.get(0);
            check(clSetKernelArg1i(thermalKernel, 2, request.width()), "thermal width");
            check(clSetKernelArg1i(thermalKernel, 3, request.height()), "thermal height");
            check(clSetKernelArg1i(thermalKernel, 4, request.spacing()), "thermal spacing");
            check(clSetKernelArg1i(thermalKernel, 5, request.seaLevel()), "thermal datum");
            long current = firstBuffer;
            long next = secondBuffer;
            for (int pass = 0; pass < request.iterations(); pass++) {
                check(clSetKernelArg1p(thermalKernel, 0, current), "thermal input");
                check(clSetKernelArg1p(thermalKernel, 1, next), "thermal output");
                check(clEnqueueNDRangeKernel(queue, thermalKernel, 1, null, stack.pointers(request.cells()), null, null, event), "thermal pass");
                executionEvents[pass] = event.get(0);
                long swap = current;
                current = next;
                next = swap;
            }
            check(clEnqueueReadBuffer(queue, current, true, 0, output, null, event), "thermal download");
            download = event.get(0);
            int[] result = new int[request.cells()];
            for (int index = 0; index < result.length; index++) {
                result[index] = output.get(index * 2);
            }
            double kernelMilliseconds = 0;
            for (long execution : executionEvents) {
                kernelMilliseconds += eventMilliseconds(execution);
            }
            return new ComputeResult(result, (System.nanoTime() - start) / 1e6, eventMilliseconds(upload),
                kernelMilliseconds, eventMilliseconds(download), bufferBytes * 2);
        } finally {
            if (queue != 0) { clFinish(queue); }
            for (long execution : executionEvents) {
                if (execution != 0) { clReleaseEvent(execution); }
            }
            if (upload != 0) { clReleaseEvent(upload); }
            if (download != 0) { clReleaseEvent(download); }
            if (secondBuffer != 0) { clReleaseMemObject(secondBuffer); }
            if (firstBuffer != 0) { clReleaseMemObject(firstBuffer); }
            MemoryUtil.memFree(output);
            MemoryUtil.memFree(input);
        }
    }

    private static String stringInfo(long device, int key) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer size = stack.mallocPointer(1);
            check(clGetDeviceInfo(device, key, (java.nio.ByteBuffer) null, size), "device string size");
            var value = stack.malloc(Math.toIntExact(size.get(0)));
            check(clGetDeviceInfo(device, key, value, null), "device string");
            return MemoryUtil.memUTF8(MemoryUtil.memAddress(value));
        }
    }

    private static long longInfo(long device, int key) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var value = stack.mallocLong(1);
            check(clGetDeviceInfo(device, key, value, null), "device ulong");
            return value.get(0);
        }
    }

    private static int intInfo(long device, int key) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var value = stack.mallocInt(1);
            check(clGetDeviceInfo(device, key, value, null), "device int");
            return value.get(0);
        }
    }

    private static double eventMilliseconds(long event) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var value = stack.mallocLong(1);
            check(clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_START, value, null), "profile start");
            long start = value.get(0);
            check(clGetEventProfilingInfo(event, CL_PROFILING_COMMAND_END, value, null), "profile end");
            return (value.get(0) - start) / 1e6;
        }
    }

    private static void check(int status, String operation) {
        if (status != CL_SUCCESS) {
            throw new IllegalStateException(operation + ": OpenCL error " + status);
        }
    }
}
