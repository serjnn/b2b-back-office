package com.corpbank.reporting.service;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.logging.PiiMaskingUtils;
import com.corpbank.reporting.config.ReportingProperties;
import com.corpbank.reporting.dto.ExportAuditEntry;
import com.corpbank.reporting.dto.FunnelReportResponse;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class ReportingService {

    private static final Logger log = LoggerFactory.getLogger(ReportingService.class);
    private static final Logger auditLog = LoggerFactory.getLogger("EXPORT_AUDIT");

    private static final List<String> EXPORT_HEADERS = List.of(
            "Deal ID",
            "Created At",
            "Status",
            "Product Type",
            "Requested Amount",
            "Approved Amount",
            "Entity Type",
            "INN (Masked)",
            "Client Name",
            "KPP (or '-')",
            "Manager Tab",
            "Docs Stage Hours",
            "Underwriting Hours",
            "Total Cycle Days",
            "SLA Breached (YES/NO)"
    );

    private static final int[] COLUMN_WIDTHS = {
            38 * 256, 26 * 256, 18 * 256, 18 * 256, 18 * 256,
            18 * 256, 16 * 256, 16 * 256, 32 * 256, 14 * 256,
            14 * 256, 18 * 256, 20 * 256, 18 * 256, 22 * 256
    };

    private static final String STAGE_DURATIONS_CTE = """
            WITH history_intervals AS (
                SELECT
                    h.deal_id,
                    h.to_status,
                    h.changed_at,
                    LEAD(h.changed_at) OVER (PARTITION BY h.deal_id ORDER BY h.changed_at ASC, h.history_id ASC) AS next_changed_at
                FROM deals.deal_status_history h
            ),
            stage_durations AS (
                SELECT
                    hi.deal_id,
                    COALESCE(SUM(CASE
                        WHEN hi.to_status = 'DOCS_PENDING'
                        THEN GREATEST(0.0, EXTRACT(EPOCH FROM (COALESCE(hi.next_changed_at, NOW()) - hi.changed_at)) / 3600.0)
                        ELSE 0.0
                    END), 0.0) AS docs_stage_hours,
                    COALESCE(SUM(CASE
                        WHEN hi.to_status = 'UNDERWRITING'
                        THEN GREATEST(0.0, EXTRACT(EPOCH FROM (COALESCE(hi.next_changed_at, NOW()) - hi.changed_at)) / 3600.0)
                        ELSE 0.0
                    END), 0.0) AS underwriting_hours
                FROM history_intervals hi
                GROUP BY hi.deal_id
            )
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ReportingProperties properties;
    private final Deque<ExportAuditEntry> recentAuditEntries = new ConcurrentLinkedDeque<>();

    public ReportingService(JdbcTemplate jdbcTemplate, ReportingProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    /**
     * Streams deals directly from PostgreSQL (autoCommit=false + fetchSize=500 cursor) into an
     * SXSSFWorkbook(100) window so heap usage stays bounded even on tens of thousands of rows.
     */
    @Transactional(readOnly = true)
    public long exportDealsToExcel(
            DealStatus status,
            ProductType productType,
            String managerTabNumber,
            String actor,
            String role,
            OutputStream outputStream) throws IOException {

        StringBuilder sql = new StringBuilder(STAGE_DURATIONS_CTE).append("""
                SELECT
                    d.deal_id,
                    d.created_at,
                    d.status,
                    d.product_type,
                    d.requested_amount,
                    d.approved_amount,
                    c.entity_type,
                    c.inn,
                    COALESCE(
                        NULLIF(le.short_name, ''),
                        le.full_name,
                        NULLIF(TRIM(CONCAT_WS(' ', ie.last_name, ie.first_name, ie.middle_name)), ''),
                        'UNKNOWN'
                    ) AS client_name,
                    COALESCE(le.kpp, '-') AS kpp,
                    d.manager_tab_number,
                    COALESCE(sd.docs_stage_hours, 0.0) AS docs_stage_hours,
                    COALESCE(sd.underwriting_hours, 0.0) AS underwriting_hours,
                    GREATEST(0.0, EXTRACT(EPOCH FROM (
                        CASE WHEN d.status IN ('CLOSED_WON', 'REJECTED') THEN d.updated_at ELSE NOW() END - d.created_at
                    )) / 86400.0) AS total_cycle_days
                FROM deals.deals d
                JOIN client_profile.clients c ON c.client_id = d.client_id
                LEFT JOIN client_profile.legal_entities le ON le.client_id = c.client_id
                LEFT JOIN client_profile.individual_entrepreneurs ie ON ie.client_id = c.client_id
                LEFT JOIN stage_durations sd ON sd.deal_id = d.deal_id
                WHERE 1=1
                """);

        List<Object> params = new ArrayList<>();
        if (status != null) {
            sql.append(" AND d.status = ? ");
            params.add(status.name());
        }
        if (productType != null) {
            sql.append(" AND d.product_type = ? ");
            params.add(productType.name());
        }
        if (managerTabNumber != null && !managerTabNumber.isBlank()) {
            sql.append(" AND d.manager_tab_number = ? ");
            params.add(managerTabNumber.trim());
        }
        sql.append(" ORDER BY d.created_at DESC, d.deal_id DESC ");

        SXSSFWorkbook workbook = new SXSSFWorkbook(properties.sxssfRowAccessWindow());
        workbook.setCompressTempFiles(true);
        AtomicInteger rowCounter = new AtomicInteger(0);

        try {
            Sheet sheet = workbook.createSheet("Deals Report");
            for (int i = 0; i < COLUMN_WIDTHS.length; i++) {
                sheet.setColumnWidth(i, COLUMN_WIDTHS[i]);
            }

            CellStyle headerStyle = workbook.createCellStyle();
            Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);

            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < EXPORT_HEADERS.size(); i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(EXPORT_HEADERS.get(i));
                cell.setCellStyle(headerStyle);
            }

            PreparedStatementCreator psc = (Connection con) -> {
                PreparedStatement ps = con.prepareStatement(
                        sql.toString(),
                        ResultSet.TYPE_FORWARD_ONLY,
                        ResultSet.CONCUR_READ_ONLY
                );
                ps.setFetchSize(properties.fetchSize());
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
                return ps;
            };

            jdbcTemplate.query(psc, rs -> {
                int dataRowIdx = rowCounter.incrementAndGet();
                writeExcelRow(sheet.createRow(dataRowIdx), rs);
            });

            workbook.write(outputStream);
            outputStream.flush();
        } finally {
            // Always clean up SXSSF temporary disk files to prevent container disk exhaustion.
            workbook.dispose();
            workbook.close();
        }

        long exported = rowCounter.get();
        recordExportAudit(actor, role, exported, status, productType);
        return exported;
    }

    @Transactional(readOnly = true)
    public FunnelReportResponse getFunnelAnalytics() {
        return getFunnelAnalytics(null);
    }

    @Transactional(readOnly = true)
    public FunnelReportResponse getFunnelAnalytics(String managerTabNumber) {
        String effectiveTab = managerTabNumber != null && !managerTabNumber.isBlank()
                ? managerTabNumber.trim()
                : null;

        Map<String, Long> countsByStatus = new LinkedHashMap<>();
        if (effectiveTab != null) {
            jdbcTemplate.query(
                    "SELECT status, COUNT(*) AS cnt FROM deals.deals WHERE manager_tab_number = ? GROUP BY status ORDER BY status",
                    rs -> {
                        countsByStatus.put(rs.getString("status"), rs.getLong("cnt"));
                    },
                    effectiveTab
            );
        } else {
            jdbcTemplate.query(
                    "SELECT status, COUNT(*) AS cnt FROM deals.deals GROUP BY status ORDER BY status",
                    rs -> {
                        countsByStatus.put(rs.getString("status"), rs.getLong("cnt"));
                    }
            );
        }

        StringBuilder summarySql = new StringBuilder(STAGE_DURATIONS_CTE).append("""
                SELECT
                    COUNT(*) AS total_deals,
                    COALESCE(AVG(COALESCE(sd.docs_stage_hours, 0.0)), 0.0) AS avg_docs_hours,
                    COALESCE(AVG(COALESCE(sd.underwriting_hours, 0.0)), 0.0) AS avg_uw_hours,
                    COALESCE(AVG(GREATEST(0.0, EXTRACT(EPOCH FROM (
                        CASE WHEN d.status IN ('CLOSED_WON', 'REJECTED') THEN d.updated_at ELSE NOW() END - d.created_at
                    )) / 86400.0)), 0.0) AS avg_cycle_days,
                    COALESCE(SUM(CASE
                        WHEN (GREATEST(0.0, EXTRACT(EPOCH FROM (
                            CASE WHEN d.status IN ('CLOSED_WON', 'REJECTED') THEN d.updated_at ELSE NOW() END - d.created_at
                        )) / 86400.0) > ?)
                        OR (COALESCE(sd.docs_stage_hours, 0.0) > ?)
                        THEN 1 ELSE 0
                    END), 0) AS sla_breached
                FROM deals.deals d
                LEFT JOIN stage_durations sd ON sd.deal_id = d.deal_id
                """);

        Object[] params;
        if (effectiveTab != null) {
            summarySql.append(" WHERE d.manager_tab_number = ? ");
            params = new Object[]{
                    properties.slaMaxTotalCycleDays(),
                    properties.slaMaxDocsStageHours(),
                    effectiveTab
            };
        } else {
            params = new Object[]{
                    properties.slaMaxTotalCycleDays(),
                    properties.slaMaxDocsStageHours()
            };
        }

        return jdbcTemplate.queryForObject(
                summarySql.toString(),
                (rs, rowNum) -> new FunnelReportResponse(
                        rs.getLong("total_deals"),
                        countsByStatus,
                        round2(rs.getDouble("avg_docs_hours")),
                        round2(rs.getDouble("avg_uw_hours")),
                        round2(rs.getDouble("avg_cycle_days")),
                        rs.getLong("sla_breached"),
                        Instant.now()
                ),
                params
        );
    }

    public List<ExportAuditEntry> getRecentAuditEntries() {
        return Collections.unmodifiableList(new ArrayList<>(recentAuditEntries));
    }

    private void writeExcelRow(Row row, ResultSet rs) throws SQLException {
        row.createCell(0).setCellValue(rs.getString("deal_id"));
        Timestamp createdAt = rs.getTimestamp("created_at");
        row.createCell(1).setCellValue(createdAt != null ? createdAt.toInstant().toString() : "");
        row.createCell(2).setCellValue(rs.getString("status"));
        row.createCell(3).setCellValue(rs.getString("product_type"));

        BigDecimal requestedAmount = rs.getBigDecimal("requested_amount");
        row.createCell(4).setCellValue(requestedAmount != null ? requestedAmount.doubleValue() : 0.0);

        BigDecimal approvedAmount = rs.getBigDecimal("approved_amount");
        if (approvedAmount != null) {
            row.createCell(5).setCellValue(approvedAmount.doubleValue());
        } else {
            row.createCell(5).setCellValue("");
        }

        row.createCell(6).setCellValue(rs.getString("entity_type"));
        row.createCell(7).setCellValue(PiiMaskingUtils.maskInn(rs.getString("inn")));
        row.createCell(8).setCellValue(rs.getString("client_name"));
        row.createCell(9).setCellValue(rs.getString("kpp"));
        row.createCell(10).setCellValue(rs.getString("manager_tab_number"));

        double docsHours = round2(rs.getDouble("docs_stage_hours"));
        double uwHours = round2(rs.getDouble("underwriting_hours"));
        double cycleDays = round2(rs.getDouble("total_cycle_days"));
        boolean slaBreached = cycleDays > properties.slaMaxTotalCycleDays()
                || docsHours > properties.slaMaxDocsStageHours();

        row.createCell(11).setCellValue(docsHours);
        row.createCell(12).setCellValue(uwHours);
        row.createCell(13).setCellValue(cycleDays);
        row.createCell(14).setCellValue(slaBreached ? "YES" : "NO");
    }

    private void recordExportAudit(
            String actor,
            String role,
            long rowsExported,
            DealStatus status,
            ProductType productType) {
        ExportAuditEntry entry = new ExportAuditEntry(
                actor,
                role,
                rowsExported,
                status != null ? status.name() : "ALL",
                productType != null ? productType.name() : "ALL",
                Instant.now()
        );
        recentAuditEntries.addFirst(entry);
        while (recentAuditEntries.size() > 100) {
            recentAuditEntries.pollLast();
        }
        auditLog.info("Deals Excel export completed actor={}, role={}, rowsExported={}, statusFilter={}, productFilter={}",
                entry.actor(), entry.role(), entry.rowsExported(), entry.statusFilter(), entry.productTypeFilter());
        log.info("Export audit logged actor={} rowsExported={}", entry.actor(), entry.rowsExported());
    }

    private double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
