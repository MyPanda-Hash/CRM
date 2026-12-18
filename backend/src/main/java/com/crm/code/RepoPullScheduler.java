package com.crm.code;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.entity.Repo;
import com.crm.mapper.RepoMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 定时拉取。每 30 分钟扫一次「到点了该拉」的仓库，单轮最多处理 batchSize 个。
 *
 * 是否到点完全在 SQL 里判断（now() - make_interval(hours => pull_interval_hours)），
 * 不依赖 JVM 时区，也不会因为服务重启而错乱。
 */
@Component
public class RepoPullScheduler {

    private static final Logger log = LoggerFactory.getLogger(RepoPullScheduler.class);

    private final RepoMapper repoMapper;
    private final RepoPullService pullService;
    private final boolean enabled;
    private final int batchSize;

    public RepoPullScheduler(RepoMapper repoMapper, RepoPullService pullService,
                             @Value("${crm.code.scheduler.enabled:true}") boolean enabled,
                             @Value("${crm.code.scheduler.batch-size:3}") int batchSize) {
        this.repoMapper = repoMapper;
        this.pullService = pullService;
        this.enabled = enabled;
        this.batchSize = Math.max(1, Math.min(batchSize, 20));
    }

    /**
     * 服务重启/异常退出会把仓库卡在 RUNNING，需要定期清理僵尸状态。
     *
     * 两个约束（踩过一次）：
     *   1) 阈值必须大于单次拉取的最长超时（浅克隆 40 分钟），否则会把还在下载的克隆误判成僵尸；
     *   2) 时间戳只是粗筛，真正在进程内持锁的仓库永远跳过 —— 时间戳判断不能替代锁。
     */
    private void clearStaleRunning() {
        try {
            java.util.List<Repo> candidates = repoMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Repo>()
                            .eq("last_pull_status", "RUNNING")
                            .lt("last_pull_at", java.time.OffsetDateTime.now().minusMinutes(90)));
            int n = 0;
            for (Repo r : candidates) {
                if (RepoPullService.isPulling(r.getId())) continue;
                repoMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Repo>()
                        .eq(Repo::getId, r.getId())
                        .set(Repo::getLastPullStatus, "FAIL")
                        .set(Repo::getLastPullMessage, "拉取超时或被服务重启中断，请重试"));
                n++;
            }
            if (n > 0) log.warn("清理僵尸拉取状态 {} 条", n);
        } catch (RuntimeException e) {
            log.warn("清理僵尸拉取状态失败", e);
        }
    }

    @Scheduled(initialDelayString = "${crm.code.scheduler.scan-seconds:1800}",
               fixedDelayString = "${crm.code.scheduler.scan-seconds:1800}")
    public void tick() {
        if (!enabled) return;
        clearStaleRunning();
        List<Repo> due;
        try {
            due = repoMapper.selectList(new QueryWrapper<Repo>()
                    .eq("pull_enabled", true)
                    .and(w -> w.isNull("last_pull_at")
                            .or()
                            .apply("last_pull_at < now() - make_interval(hours => pull_interval_hours)"))
                    .orderByAsc("last_pull_at")
                    .last("limit " + batchSize));
        } catch (RuntimeException e) {
            log.warn("定时拉取扫描失败", e);
            return;
        }
        if (due.isEmpty()) return;
        log.info("定时拉取：本轮 {} 个仓库", due.size());
        for (Repo repo : due) {
            try {
                RepoPullService.PullOutcome out = pullService.pullScheduled(repo);
                log.info("定时拉取 repo={} name={} ok={} msg={}",
                        repo.getId(), repo.getName(), out.success(), out.message());
            } catch (RuntimeException e) {
                log.warn("定时拉取异常 repo={}", repo.getId(), e);
            }
        }
    }
}
