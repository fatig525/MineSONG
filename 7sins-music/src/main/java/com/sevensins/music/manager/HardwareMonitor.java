package com.sevensins.music.manager;

import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.GlobalMemory;
import oshi.hardware.GraphicsCard;
import oshi.hardware.HardwareAbstractionLayer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Reads the real hardware of the user's PC through OSHI (shipped with Minecraft).
 * GPU load / temperature / VRAM use the NVIDIA driver's nvidia-smi when present.
 * Anything that cannot be read stays NaN and the UI shows "N/A". Nothing is simulated.
 * Sampling only runs while the SPEC page is open.
 */
public final class HardwareMonitor {
    public static final class Snapshot {
        public String cpuName = "N/A";
        public double cpuUsage = Double.NaN, cpuTemp = Double.NaN;
        public String gpuName = "N/A";
        public double gpuUsage = Double.NaN, gpuTemp = Double.NaN, vramUsedMb = Double.NaN, vramTotalMb = Double.NaN;
        public long ramTotal, ramUsed, ramAvailable;
    }

    private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "7sins-hardware");
        t.setDaemon(true);
        return t;
    });
    private volatile Snapshot snapshot = new Snapshot();
    private volatile long lastTouch;
    private HardwareAbstractionLayer hal;
    private CentralProcessor cpu;
    private long[] prevTicks;
    private String oshiGpuName = "N/A";
    private double oshiVramMb = Double.NaN;
    private boolean nvidiaSmi = true;

    public void start() {
        exec.scheduleWithFixedDelay(this::sample, 0, 1, TimeUnit.SECONDS);
    }

    /** Called by the SPEC page every frame so sampling stays active only while visible. */
    public Snapshot snapshot() {
        lastTouch = System.currentTimeMillis();
        return snapshot;
    }

    private void sample() {
        try {
            if (hal == null) init();
            if (System.currentTimeMillis() - lastTouch > 3000) return;

            Snapshot s = new Snapshot();
            s.cpuName = cpu.getProcessorIdentifier().getName().trim();
            s.cpuUsage = cpu.getSystemCpuLoadBetweenTicks(prevTicks) * 100.0;
            prevTicks = cpu.getSystemCpuLoadTicks();
            double t = hal.getSensors().getCpuTemperature();
            s.cpuTemp = t > 1 && t < 150 ? t : Double.NaN;

            GlobalMemory m = hal.getMemory();
            s.ramTotal = m.getTotal();
            s.ramAvailable = m.getAvailable();
            s.ramUsed = s.ramTotal - s.ramAvailable;

            s.gpuName = oshiGpuName;
            s.vramTotalMb = oshiVramMb;
            if (nvidiaSmi) readNvidia(s);
            snapshot = s;
        } catch (Throwable e) {
            // keep the last good snapshot
        }
    }

    private void init() {
        SystemInfo si = new SystemInfo();
        hal = si.getHardware();
        cpu = hal.getProcessor();
        prevTicks = cpu.getSystemCpuLoadTicks();
        List<GraphicsCard> cards = hal.getGraphicsCards();
        GraphicsCard best = null;
        for (GraphicsCard c : cards) {
            if (best == null || c.getVRam() > best.getVRam()) best = c;
        }
        if (best != null) {
            oshiGpuName = best.getName();
            if (best.getVRam() > 0) oshiVramMb = best.getVRam() / (1024.0 * 1024.0);
        }
    }

    private void readNvidia(Snapshot s) {
        for (String exe : new String[]{"nvidia-smi", "C:\\Windows\\System32\\nvidia-smi.exe"}) {
            try {
                Process p = new ProcessBuilder(exe,
                        "--query-gpu=name,utilization.gpu,temperature.gpu,memory.used,memory.total",
                        "--format=csv,noheader,nounits").redirectErrorStream(true).start();
                String line;
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    line = r.readLine();
                }
                if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly();
                if (line == null) continue;
                String[] f = line.split(",");
                if (f.length < 5) continue;
                s.gpuName = f[0].trim();
                s.gpuUsage = num(f[1]);
                s.gpuTemp = num(f[2]);
                s.vramUsedMb = num(f[3]);
                s.vramTotalMb = num(f[4]);
                return;
            } catch (Exception ignored) {
                // try next location
            }
        }
        nvidiaSmi = false; // not an NVIDIA GPU / driver tool missing: stop trying
    }

    private static double num(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    public void shutdown() { exec.shutdownNow(); }
}
