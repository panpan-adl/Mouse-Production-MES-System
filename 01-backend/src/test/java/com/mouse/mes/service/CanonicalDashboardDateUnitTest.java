package com.mouse.mes.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class CanonicalDashboardDateUnitTest {
    JdbcTemplate db;
    CanonicalDashboardService service;

    @BeforeEach void setup(){
        db=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:dashboard_"+System.nanoTime()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        db.execute("CREATE TABLE t_production_plan(id BIGINT,start_date DATE,end_date DATE,product_name VARCHAR(30),completed_quantity INT,order_id BIGINT)");
        db.execute("CREATE TABLE mm_work_order(id BIGINT,plan_id BIGINT,status VARCHAR(30))");
        db.execute("CREATE TABLE mm_task_context(task_id BIGINT,work_order_id BIGINT,operation_id BIGINT,station_id BIGINT)");
        db.execute("CREATE TABLE mm_task_slot(task_id BIGINT,start_at TIMESTAMP,end_at TIMESTAMP,quantity INT)");
        db.execute("CREATE TABLE mm_inspection(source_id BIGINT,source_type VARCHAR(20),created_at TIMESTAMP)");
        db.execute("CREATE TABLE mm_operation(id BIGINT,is_key INT)");
        db.execute("CREATE TABLE mm_station(id BIGINT,workshop_id BIGINT)");
        db.update("INSERT INTO t_production_plan VALUES(1,'2026-11-18','2026-11-21','A100',240,1)");
        db.update("INSERT INTO mm_work_order VALUES(1,1,'PRODUCTION_COMPLETED')");
        db.update("INSERT INTO mm_operation VALUES(1,0),(4,1)");
        db.update("INSERT INTO mm_task_context VALUES(10,1,1,1),(40,1,4,1)");
        db.update("INSERT INTO mm_station VALUES(1,7)");
        db.update("INSERT INTO mm_task_slot VALUES(10,'2026-11-18 08:00:00','2026-11-18 18:00:00',240),(40,'2026-11-21 08:00:00','2026-11-21 18:00:00',240)");
        service=new CanonicalDashboardService(db);
    }
    LocalDateTime start(String date){return LocalDate.parse(date).atStartOfDay();}

    @Test void completionDayIncludesOrderThatStartedEarlier(){
        var from=start("2026-11-21");
        assertEquals(1,service.scopedWorkOrders(from,from.plusDays(1),"all").size());
        assertEquals(240,service.scheduledOutputQuantity("1",from,from.plusDays(1)));
    }
    @Test void earlyStageIsNotCountedAsFinishedProductPlan(){
        var from=start("2026-11-18");
        assertEquals(1,service.scopedWorkOrders(from,from.plusDays(1),"all").size());
        assertEquals(0,service.scheduledOutputQuantity("1",from,from.plusDays(1)));
    }
    @Test void delayedInspectionRemainsVisibleAfterPlannedEnd(){
        db.update("INSERT INTO mm_inspection VALUES(40,'TASK','2026-11-23 09:00:00')");
        var from=start("2026-11-23");
        assertEquals(1,service.scopedWorkOrders(from,from.plusDays(1),"all").size());
        assertEquals(0,service.scheduledOutputQuantity("1",from,from.plusDays(1)));
    }
    @Test void finishedOrderDoesNotReappearOnInactiveDate(){
        var from=start("2026-11-22");
        assertTrue(service.scopedWorkOrders(from,from.plusDays(1),"all").isEmpty());
    }
    @Test void workshopFilterStillAppliesToMultiDayOrders(){
        var from=start("2026-11-21");
        assertEquals(1,service.scopedWorkOrders(from,from.plusDays(1),"workshop:7").size());
        assertTrue(service.scopedWorkOrders(from,from.plusDays(1),"workshop:8").isEmpty());
    }
}
