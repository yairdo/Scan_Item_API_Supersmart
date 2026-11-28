package com.supersmart.scanitem.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Hot-path read: one indexed query (unique barcode/PLU + the branch_price PK). Plain JDBC on purpose: it is
 * read-only, projected straight into a record, and needs no entity state.
 */
@Repository
public class CatalogRepository {

    private static final String SELECT = """
            SELECT p.id, p.barcode, p.plu, p.name, p.category_id, p.type, bp.price_agorot
            FROM product p
            LEFT JOIN branch_price bp ON bp.product_id = p.id AND bp.branch_id = ?
            """;

    private final JdbcTemplate jdbc;

    public CatalogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<CatalogItem> findByBarcode(long branchId, String barcode) {
        return jdbc.query(SELECT + " WHERE p.barcode = ?", CatalogRepository::map, branchId, barcode).stream().findFirst();
    }

    public Optional<CatalogItem> findByPlu(long branchId, String plu) {
        return jdbc.query(SELECT + " WHERE p.plu = ?", CatalogRepository::map, branchId, plu).stream().findFirst();
    }

    private static CatalogItem map(ResultSet rs, int row) throws SQLException {
        return new CatalogItem(
                rs.getLong("id"),
                rs.getString("barcode"),
                rs.getString("plu"),
                rs.getString("name"),
                rs.getLong("category_id"),
                ProductType.valueOf(rs.getString("type")),
                rs.getObject("price_agorot", Long.class));
    }
}
