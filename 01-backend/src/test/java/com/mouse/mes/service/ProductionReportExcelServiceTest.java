package com.mouse.mes.service;

import com.mouse.mes.entity.ProductionReport;
import com.mouse.mes.entity.ProductionTask;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ProductionReportExcelServiceTest {
    @Test
    void exportsProductionReportRowsWithTaskContext() throws Exception {
        ProductionTask task = new ProductionTask();
        task.setId(7L);
        task.setTaskNo("TASK-007");
        task.setProductName("无线鼠标");

        ProductionReport report = new ProductionReport();
        report.setTaskId(7L);
        report.setReportUserName("张三");
        report.setReportQuantity(20);
        report.setQualifiedQuantity(19);
        report.setDefectQuantity(1);
        report.setReportTime(new Date());
        report.setRemark("首批报工");

        byte[] bytes = new ProductionReportExcelService().export(List.of(report), List.of(task));

        assertNotNull(bytes);
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = workbook.getSheet("生产报工");
            assertNotNull(sheet);
            assertEquals("任务编号", sheet.getRow(0).getCell(1).getStringCellValue());
            assertEquals("TASK-007", sheet.getRow(1).getCell(1).getStringCellValue());
            assertEquals("无线鼠标", sheet.getRow(1).getCell(2).getStringCellValue());
            assertEquals(20, sheet.getRow(1).getCell(4).getNumericCellValue());
            assertEquals("首批报工", sheet.getRow(1).getCell(8).getStringCellValue());
        }
    }
}
