package com.mouse.mes.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Repairs the menu catalog omitted by early database initialization scripts. */
@Component
public class MenuCatalogMigration implements ApplicationRunner {
    private final JdbcTemplate db;

    public MenuCatalogMigration(JdbcTemplate db) {
        this.db = db;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String[][] menus = {
                {"home", "首页", "/"}, {"overview", "业务总览", "/dashboard"},
                {"foundation", "基础配置中心", "/foundation/units"},
                {"manufacturing", "制造与质量放行", "/manufacturing"},
                {"fulfillment", "生产与仓储流程总览", "/fulfillment"},
                {"customer", "客户管理", "/order/customer"}, {"order", "订单列表", "/order/list"},
                {"material_requests", "物料需求", "/inventory/material-requests"},
                {"purchase_requests", "采购需求", "/purchase/requests"},
                {"purchase_order", "采购订单", "/purchase/order"},
                {"purchase_receipts", "采购收货", "/purchase/receipts"},
                {"purchase_returns", "供应商退货", "/purchase/returns"},
                {"supplier", "供应商管理", "/purchase/supplier"},
                {"work_orders", "生产工单", "/production/work-orders"},
                {"production_plan", "生产计划", "/production/plan"},
                {"production_task", "生产任务", "/production/task"},
                {"production_report", "生产报工", "/production/report"},
                {"quality_tasks", "质检任务", "/quality/tasks"},
                {"quality_check", "质检记录", "/quality/check"},
                {"inventory", "仓库库存", "/inventory/warehouse"},
                {"warehouses", "仓库设置", "/foundation/warehouses"},
                {"areas", "库区设置", "/foundation/areas"}, {"locations", "库位设置", "/foundation/locations"},
                {"material", "物料管理", "/inventory/material"}, {"stock_in", "入库管理", "/inventory/in"},
                {"stock_out", "出库管理", "/inventory/out"},
                {"production_issue", "生产领料", "/inventory/production-issue"},
                {"production_return", "生产退料", "/inventory/production-return"},
                {"product_receipts", "产成品入库", "/inventory/product-receipts"},
                {"packages", "装箱管理", "/inventory/packages"},
                {"shipments", "销售发货", "/inventory/shipments"}, {"trace", "库存追溯", "/inventory/trace"},
                {"attendance", "考勤管理", "/attendance"}, {"equipment", "设备台账", "/equipment/list"},
                {"maintenance", "设备维修管理", "/equipment/maintenance"},
                {"periodic", "定期保养计划", "/equipment/periodic"},
                {"finance", "财务看板", "/cfo"}, {"users", "员工管理", "/system/user"},
                {"roles", "岗位与权限管理", "/system/role"},
                {"departments", "部门管理", "/system/department"}, {"logs", "日志管理", "/system/logs"},
                {"positions", "岗位档案", "/foundation/positions"},
                {"user_positions", "员工岗位分配", "/foundation/user-positions"},
                {"menus", "菜单管理", "/foundation/menus"},
                {"role_menus", "角色菜单权限", "/foundation/role-menus"}
        };
        for (String[] menu : menus) {
            db.update("INSERT INTO mm_menu(code,name,path,parent_id) VALUES(?,?,?,NULL) " +
                            "ON DUPLICATE KEY UPDATE name=VALUES(name),path=VALUES(path)",
                    menu[0], menu[1], menu[2]);
        }
        db.update("INSERT IGNORE INTO mm_role_menu(role_id,menu_id) SELECT 9,id FROM mm_menu");
    }
}
