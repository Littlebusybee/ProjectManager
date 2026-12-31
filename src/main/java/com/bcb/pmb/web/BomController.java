package com.bcb.pmb.web;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.CsvUtil;
import com.bcb.pmb.common.I18n;
import com.bcb.pmb.common.Maps;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.BomRepo;
import com.bcb.pmb.repo.ProjectRepo;
import com.bcb.pmb.repo.SystemRepo;
import com.bcb.pmb.security.AuthInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** BOM: create, inline update, bulk status, CSV import and export. */
@RestController
@RequestMapping("/api/bom")
public class BomController {

    /** English header row; the canonical export shape. */
    private static final List<String> HEADERS_EN = List.of("Item Code", "Name", "Spec", "Category", "Brand",
            "Qty", "Unit", "Unit Price", "Supplier", "Purchase Status", "Lead Time (days)", "Quote Date", "Notes");

    /** Chinese header row, used when the request asks for zh. */
    private static final List<String> HEADERS_ZH = List.of("物料编码", "名称", "规格型号", "类别", "品牌",
            "数量", "单位", "含税单价", "供应商", "采购状态", "交期（天）", "报价日期", "备注");

    /** Header row matching the request locale. */
    private static List<String> headers() {
        return "zh".equalsIgnoreCase(I18n.locale().getLanguage()) ? HEADERS_ZH : HEADERS_EN;
    }

    private static final Map<String, String> HEADER_MAP = new HashMap<>();

    static {
        HEADER_MAP.put("Item Code", "code");
        HEADER_MAP.put("Code", "code");
        HEADER_MAP.put("Model", "code");
        HEADER_MAP.put("code", "code");
        HEADER_MAP.put("Name", "name");
        HEADER_MAP.put("Item Name", "name");
        HEADER_MAP.put("Item", "name");
        HEADER_MAP.put("name", "name");
        HEADER_MAP.put("Spec", "spec");
        HEADER_MAP.put("Specification", "spec");
        HEADER_MAP.put("Description", "spec");
        HEADER_MAP.put("spec", "spec");
        HEADER_MAP.put("Category", "category");
        HEADER_MAP.put("Type", "category");
        HEADER_MAP.put("category", "category");
        HEADER_MAP.put("Brand", "brand");
        HEADER_MAP.put("brand", "brand");
        HEADER_MAP.put("Qty", "qty");
        HEADER_MAP.put("qty", "qty");
        HEADER_MAP.put("quantity", "qty");
        HEADER_MAP.put("Unit", "unit");
        HEADER_MAP.put("unit", "unit");
        HEADER_MAP.put("Unit Price", "unit_price");
        HEADER_MAP.put("Price", "unit_price");
        HEADER_MAP.put("Unit Price (tax incl.)", "unit_price");
        HEADER_MAP.put("price", "unit_price");
        HEADER_MAP.put("unit_price", "unit_price");
        HEADER_MAP.put("Supplier", "supplier");
        HEADER_MAP.put("supplier", "supplier");
        HEADER_MAP.put("vendor", "supplier");
        HEADER_MAP.put("Purchase Status", "purchase_status");
        HEADER_MAP.put("Status", "purchase_status");
        HEADER_MAP.put("purchase_status", "purchase_status");
        HEADER_MAP.put("Lead Time (days)", "lead_days");
        HEADER_MAP.put("Lead Time", "lead_days");
        HEADER_MAP.put("lead_days", "lead_days");
        HEADER_MAP.put("Quote Date", "quote_date");
        HEADER_MAP.put("quote_date", "quote_date");
        HEADER_MAP.put("Notes", "notes");
        HEADER_MAP.put("notes", "notes");
        HEADER_MAP.put("remark", "notes");

        // Chinese aliases, so a spreadsheet kept in Chinese imports as-is
        HEADER_MAP.put("物料编码", "code");
        HEADER_MAP.put("编码", "code");
        HEADER_MAP.put("型号", "code");
        HEADER_MAP.put("物料名称", "name");
        HEADER_MAP.put("名称", "name");
        HEADER_MAP.put("品名", "name");
        HEADER_MAP.put("规格型号", "spec");
        HEADER_MAP.put("规格", "spec");
        HEADER_MAP.put("类别", "category");
        HEADER_MAP.put("分类", "category");
        HEADER_MAP.put("品牌", "brand");
        HEADER_MAP.put("数量", "qty");
        HEADER_MAP.put("单位", "unit");
        HEADER_MAP.put("含税单价", "unit_price");
        HEADER_MAP.put("单价", "unit_price");
        HEADER_MAP.put("供应商", "supplier");
        HEADER_MAP.put("厂家", "supplier");
        HEADER_MAP.put("采购状态", "purchase_status");
        HEADER_MAP.put("状态", "purchase_status");
        HEADER_MAP.put("交期（天）", "lead_days");
        HEADER_MAP.put("交期", "lead_days");
        HEADER_MAP.put("报价日期", "quote_date");
        HEADER_MAP.put("备注", "notes");
    }

    private final BomRepo repo;
    private final ProjectRepo projects;
    private final SystemRepo system;

    public BomController(BomRepo repo, ProjectRepo projects, SystemRepo system) {
        this.repo = repo;
        this.projects = projects;
        this.system = system;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) Long project_id,
                                    @RequestParam(defaultValue = "") String category,
                                    @RequestParam(defaultValue = "") String status,
                                    @RequestParam(defaultValue = "") String q,
                                    @RequestParam(name = "include_archived", defaultValue = "0") int includeArchived) {
        if (project_id != null && project_id > 0 && includeArchived != 1) {
            // Opening an archived project's own BOM tab must still show its rows
            includeArchived = 1;
        }
        List<Map<String, Object>> items = repo.list(project_id, category, status, q, includeArchived == 1);
        double total = 0;
        for (Map<String, Object> it : items) {
            total += Values.dbl(it.get("amount"));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", Values.round2(total));
        return out;
    }

    /** Values already used on other lines, so the add-item form can offer them as suggestions. */
    @GetMapping("/suggestions")
    public Map<String, List<String>> suggestions() {
        return repo.suggestions(30);
    }

    /** Details of the newest line with this name; empty when the name has never been used. */
    @GetMapping("/history")
    public Map<String, Object> history(@RequestParam(defaultValue = "") String name) {
        Map<String, Object> row = repo.latestByName(name);
        if (row == null) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (String f : List.of("code", "spec", "category", "brand", "unit", "unit_price", "supplier",
                "purchase_status", "lead_days")) {
            out.put(f, row.get(f));
        }
        return out;
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        long pid = Values.lng(body.get("project_id"));
        if (pid <= 0) {
            throw new ApiException("error.missing_project_id");
        }
        if (!projects.exists(pid)) {
            throw new ApiException("error.project_not_found", 404);
        }
        String name = Maps.require(body, "name", "field.item_name");
        Map<String, Object> v = defaults();
        v.putAll(Maps.numbers(Maps.pick(body, BomRepo.FIELDS), BomRepo.NUMERIC));
        v.put("name", name);
        requireNonNegative(v);
        long id = repo.insert(pid, v);
        system.log(AuthInterceptor.user(req).username(), "Add Item", "bom", id, name);
        return Map.of("id", id);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body,
                                      HttpServletRequest req) {
        if (repo.get(id) == null) {
            throw new ApiException("error.item_not_found", 404);
        }
        Map<String, Object> data = Maps.numbers(Maps.pick(body, BomRepo.FIELDS), BomRepo.NUMERIC);
        if (data.containsKey("name") && Values.str(data.get("name")).isEmpty()) {
            throw new ApiException("error.item_name_required");
        }
        requireNonNegative(data);
        repo.update(id, data);
        system.log(AuthInterceptor.user(req).username(), "Update Item", "bom", id,
                String.join(",", data.keySet()));
        return Map.of("ok", true);
    }

    /** Quantity and unit price are magnitudes: a negative one silently eats the project total. */
    private void requireNonNegative(Map<String, Object> m) {
        for (String f : List.of("qty", "unit_price", "lead_days")) {
            if (m.containsKey(f) && Values.dbl(m.get(f), 0) < 0) {
                throw new ApiException("error.negative_number");
            }
        }
    }

    /** A totals row carries a label in the name column and numbers only in the amount column. */
    private boolean isTotalRow(String name, List<String> row) {
        if (!(name.equalsIgnoreCase("total") || name.equals("合计") || name.equals("总计")
                || name.equalsIgnoreCase(I18n.tr("csv.total")))) {
            return false;
        }
        String amount = row.get(row.size() - 1);
        return !Values.str(amount).isEmpty();
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id, HttpServletRequest req) {
        Map<String, Object> item = repo.get(id);
        if (item == null) {
            throw new ApiException("error.item_not_found", 404);
        }
        repo.delete(id);
        system.log(AuthInterceptor.user(req).username(), "Delete Item", "bom", id, Values.str(item.get("name")));
        return Map.of("ok", true);
    }

    @PostMapping("/bulk")
    public Map<String, Object> bulk(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        List<Long> ids = Maps.longs(body.get("ids"));
        Map<String, Object> patch = Maps.pick(body, List.of("purchase_status", "category", "supplier"));
        if (ids.isEmpty() || patch.isEmpty()) {
            throw new ApiException("error.missing_ids_or_fields");
        }
        int n = repo.bulk(ids, patch);
        system.log(AuthInterceptor.user(req).username(), "Bulk Update Items", "bom", null, n + " rows");
        return Map.of("updated", n);
    }

    /** Overwrite mode deletes first, so the whole import runs in one transaction: a bad row rolls it all back */
    @Transactional
    @PostMapping("/import")
    public Map<String, Object> importCsv(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        long pid = Values.lng(body.get("project_id"));
        if (!projects.exists(pid)) {
            throw new ApiException("error.project_not_found", 404);
        }
        String csv = Values.str(body.get("csv"));
        if (csv.isEmpty()) {
            throw new ApiException("error.csv_empty");
        }
        boolean replace = "replace".equals(Values.str(body.get("mode")));

        List<List<String>> rows = CsvUtil.parse(csv);
        if (rows.size() < 2) {
            throw new ApiException("error.csv_no_rows");
        }
        Map<String, Integer> mapping = new HashMap<>();
        List<String> header = rows.get(0);
        for (int i = 0; i < header.size(); i++) {
            String key = HEADER_MAP.get(Values.str(header.get(i)));
            if (key == null) {
                key = HEADER_MAP.get(Values.str(header.get(i)).toLowerCase());
            }
            if (key != null) {
                mapping.put(key, i);
            }
        }
        if (!mapping.containsKey("name")) {
            throw new ApiException("error.csv_no_name");
        }
        if (replace) {
            repo.deleteByProject(pid);
        }

        List<String> errors = new ArrayList<>();
        int ok = 0;
        for (int r = 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            boolean blank = true;
            for (String c : row) {
                if (!Values.str(c).isEmpty()) {
                    blank = false;
                    break;
                }
            }
            if (blank) {
                continue;
            }
            String[] cells = row.toArray(new String[0]);
            final List<String> line = row;
            java.util.function.Function<String, String> cell = key -> {
                Integer idx = mapping.get(key);
                if (idx == null || idx >= line.size()) {
                    return "";
                }
                return Values.str(line.get(idx));
            };
            String name = cell.apply("name");
            if (name.isEmpty()) {
                if (errors.size() < 20) {
                    errors.add("Row " + (r + 1) + ": empty name, skipped");
                }
                continue;
            }
            // An exported file ends with a blank line and a "Total" line: feeding it back must not
            // create an item called Total with qty 1 and price 0
            if (isTotalRow(name, row)) {
                continue;
            }
            double qty = Values.dbl(cell.apply("qty"), 1);
            double price = Values.dbl(cell.apply("unit_price"), 0);
            if (qty < 0 || price < 0) {
                if (errors.size() < 20) {
                    errors.add("Row " + (r + 1) + ": negative qty or price, skipped");
                }
                continue;
            }
            Map<String, Object> v = defaults();
            v.put("code", cell.apply("code"));
            v.put("spec", cell.apply("spec"));
            v.put("category", Values.str(cell.apply("category"), "Other"));
            v.put("brand", cell.apply("brand"));
            v.put("qty", qty);
            v.put("unit", Values.str(cell.apply("unit"), "pcs"));
            v.put("unit_price", price);
            v.put("supplier", cell.apply("supplier"));
            v.put("purchase_status", Values.str(cell.apply("purchase_status"), "To Quote"));
            v.put("lead_days", Values.i(cell.apply("lead_days"), 0));
            v.put("quote_date", cell.apply("quote_date"));
            v.put("notes", cell.apply("notes"));
            v.put("sort_order", ok);
            v.put("name", name);
            repo.insert(pid, v);
            ok++;
        }
        system.log(AuthInterceptor.user(req).username(), "Import Items", "bom", pid,
                "OK " + ok + " rows" + (replace ? " (overwrite mode)" : ""));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("imported", ok);
        out.put("errors", errors);
        return out;
    }

    @GetMapping("/template")
    public ResponseEntity<byte[]> template() {
        List<List<Object>> rows = new ArrayList<>();
        rows.add(List.<Object>of("MCU-001", "Main Chip", "STM32F103C8T6", "Electronics", "ST", 2, "pcs", 8.5,
                "LCSC", "To Quote", 7, "", I18n.tr("csv.sample_note")));
        rows.add(List.<Object>of("CASE-01", "Enclosure", "ABS black 100x60x25", "Mechanical", "", 1, "set", 25,
                "", "To Quote", 10, "", ""));
        return csvResponse("BOM-import-template.csv", CsvUtil.toCsv(headers(), rows));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) Long project_id) {
        String pname = "All";
        if (project_id != null && project_id > 0) {
            Map<String, Object> p = projects.get(project_id);
            if (p != null) {
                pname = Values.str(p.get("name"), "Project " + project_id);
            }
        }
        List<Map<String, Object>> items = repo.list(project_id, "", "", "");
        List<List<Object>> rows = new ArrayList<>();
        double total = 0;
        for (Map<String, Object> it : items) {
            double amount = Values.dbl(it.get("amount"));
            total += amount;
            rows.add(List.<Object>of(Values.str(it.get("code")), Values.str(it.get("name")),
                    Values.str(it.get("spec")), Values.str(it.get("category")), Values.str(it.get("brand")),
                    it.get("qty"), Values.str(it.get("unit")), it.get("unit_price"),
                    Values.str(it.get("supplier")), Values.str(it.get("purchase_status")),
                    Values.i(it.get("lead_days"), 0), Values.str(it.get("quote_date")),
                    Values.str(it.get("notes")), Values.round2(amount)));
        }
        rows.add(List.<Object>of("", "", "", "", "", "", "", "", "", "", "", "", "", ""));
        rows.add(List.<Object>of("", I18n.tr("csv.total"), "", "", "", "", "", "", "", "", "", "", "",
                Values.round2(total)));
        List<String> header = new ArrayList<>(headers());
        header.add(I18n.tr("csv.subtotal"));
        String filename = "BOM_" + pname + "_" + Values.today() + ".csv";
        return csvResponse(filename, CsvUtil.toCsv(header, rows));
    }

    private ResponseEntity<byte[]> csvResponse(String filename, byte[] data) {
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"bom.csv\"; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body(data);
    }

    private Map<String, Object> defaults() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("code", "");
        v.put("spec", "");
        v.put("category", "Other");
        v.put("brand", "");
        v.put("qty", 1.0);
        v.put("unit", "pcs");
        v.put("unit_price", 0.0);
        v.put("supplier", "");
        v.put("purchase_status", "To Quote");
        v.put("lead_days", 0);
        v.put("quote_date", "");
        v.put("notes", "");
        v.put("sort_order", 0);
        return v;
    }
}
