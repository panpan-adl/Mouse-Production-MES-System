package com.mouse.mes.impl;

import com.mouse.mes.entity.ProductionReport;
import com.mouse.mes.entity.ProductionTask;
import com.mouse.mes.mapper.ProductionReportMapper;
import com.mouse.mes.mapper.ProductionTaskMapper;
import com.mouse.mes.service.FoundationService;
import com.mouse.mes.service.LineStockService;
import com.mouse.mes.service.ReportMaterialIssueService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReportAutoIssueTest {
    private final FoundationService foundation = mock(FoundationService.class);
    private final ReportMaterialIssueService materials = mock(ReportMaterialIssueService.class);
    private final LineStockService line = mock(LineStockService.class);
    private final ProductionTaskMapper tasks = mock(ProductionTaskMapper.class);
    private final ProductionReportMapper reports = mock(ProductionReportMapper.class);
    private final ProductionTaskServiceImpl taskService = new ProductionTaskServiceImpl();
    private final ProductionReportServiceImpl reportService = new ProductionReportServiceImpl();

    @BeforeEach void setup() {
        for (Object service : List.of(taskService, reportService)) {
            ReflectionTestUtils.setField(service, "foundationService", foundation);
            ReflectionTestUtils.setField(service, "reportMaterialIssue", materials);
            ReflectionTestUtils.setField(service, "lineStock", line);
            ReflectionTestUtils.setField(service, "productionTaskMapper", tasks);
            ReflectionTestUtils.setField(service, "productionReportMapper", reports);
        }
        var task = new ProductionTask();
        task.setId(149L); task.setPlanId(50L); task.setQuantity(300);
        task.setAssignedUserId(20L); task.setTaskStatus(2);
        when(tasks.findById(149L)).thenReturn(task);
        when(reports.findByTaskId(149L)).thenReturn(List.of());
        doAnswer(call -> { ((ProductionReport) call.getArgument(0)).setId(99L); return 1; })
                .when(reports).insert(any(ProductionReport.class));
    }

    @Test void taskReportAutomaticallyIssuesThenConsumesAndAdvancesToQc() {
        var updated = taskService.report(149L, 20L, "Operator", 300, "done");
        assertEquals(ProductionTask.STATUS_PENDING_QC, updated.getTaskStatus());
        var order = inOrder(foundation, materials, reports, line, tasks);
        order.verify(foundation).lockTask(149L);
        order.verify(foundation).checkTaskPredecessors(149L, false);
        order.verify(reports).getTaskSummary(149L);
        order.verify(materials).issueForReport(149L, 300, 20L);
        order.verify(reports).insert(any());
        order.verify(line).reported(149, 99, 300);
        order.verify(tasks).update(any());
        verify(foundation, never()).checkTaskPredecessors(anyLong());
    }

    @Test void directReportEntryUsesSameAutoIssueBeforeSaving() {
        var report = new ProductionReport();
        report.setTaskId(149L); report.setReportQuantity(100); report.setReportUserId(20L);
        reportService.create(report);
        var order = inOrder(materials, reports, line);
        order.verify(materials).issueForReport(149L, 100, 20L);
        order.verify(reports).insert(report);
        order.verify(line).reported(149, 99, 100);
        verify(foundation, never()).checkTaskPredecessors(anyLong());
    }

    @Test void shortageDoesNotSaveReportOrUpdateTask() {
        doThrow(new IllegalArgumentException("库存不足")).when(materials).issueForReport(149, 100, 20);
        assertThrows(IllegalArgumentException.class, () -> taskService.report(149L, 20L, "Operator", 100, ""));
        verify(reports, never()).insert(any());
        verify(tasks, never()).update(any());
        verifyNoInteractions(line);
    }

    @Test void unauthorizedAndExcessReportsNeverIssueMaterials() {
        assertThrows(RuntimeException.class, () -> taskService.report(149L, 21L, "Other", 1, ""));
        assertThrows(RuntimeException.class, () -> taskService.report(149L, 20L, "Operator", 301, ""));
        verifyNoInteractions(materials);
    }
}
