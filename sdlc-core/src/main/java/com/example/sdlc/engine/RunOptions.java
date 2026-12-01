package com.example.sdlc.engine;

import com.example.sdlc.model.Enums.Autonomy;
import com.example.sdlc.workspace.BuildRunner;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Run-level configuration, including the hard budgets that bound agent autonomy. */
public record RunOptions(
        Path targetRepo,
        Path runsDir,
        Autonomy autonomy,
        BuildRunner.Mode buildMode,
        int parallelism,
        int maxStageExecutions,
        Duration maxWallClock,
        String haltAfterStage,
        boolean echoAudit) {

    public static RunOptions defaults(Path target, Path runsDir) {
        return new RunOptions(target, runsDir, Autonomy.GUARDED, BuildRunner.Mode.AUTO, 4, 80,
                Duration.ofMinutes(30), null, true);
    }

    public RunOptions withAutonomy(Autonomy a) {
        return new RunOptions(targetRepo, runsDir, a, buildMode, parallelism, maxStageExecutions, maxWallClock, haltAfterStage, echoAudit);
    }

    public RunOptions withBuild(BuildRunner.Mode m) {
        return new RunOptions(targetRepo, runsDir, autonomy, m, parallelism, maxStageExecutions, maxWallClock, haltAfterStage, echoAudit);
    }

    public RunOptions withHaltAfter(String stage) {
        return new RunOptions(targetRepo, runsDir, autonomy, buildMode, parallelism, maxStageExecutions, maxWallClock, stage, echoAudit);
    }

    public RunOptions withEcho(boolean echo) {
        return new RunOptions(targetRepo, runsDir, autonomy, buildMode, parallelism, maxStageExecutions, maxWallClock, haltAfterStage, echo);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("targetRepo", targetRepo.toString());
        m.put("runsDir", runsDir.toString());
        m.put("autonomy", autonomy.name());
        m.put("buildMode", buildMode.name());
        m.put("parallelism", parallelism);
        m.put("maxStageExecutions", maxStageExecutions);
        m.put("maxWallClockSeconds", maxWallClock.toSeconds());
        m.put("haltAfterStage", haltAfterStage);
        return m;
    }

    public static RunOptions fromJson(Map<String, Object> m, boolean echo) {
        return new RunOptions(Path.of((String) m.get("targetRepo")), Path.of((String) m.get("runsDir")),
                Autonomy.valueOf((String) m.get("autonomy")), BuildRunner.Mode.valueOf((String) m.get("buildMode")),
                ((Number) m.get("parallelism")).intValue(), ((Number) m.get("maxStageExecutions")).intValue(),
                Duration.ofSeconds(((Number) m.get("maxWallClockSeconds")).longValue()), null, echo);
    }
}
