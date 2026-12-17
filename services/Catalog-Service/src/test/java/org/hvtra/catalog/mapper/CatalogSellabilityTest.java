package org.hvtra.catalog.mapper;

import org.hvtra.catalog.entity.Category;
import org.hvtra.catalog.entity.Product;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogSellabilityTest {
    @Test
    void onlyVariantStatusControlsSaleForExistingLinks() {
        ProductMapper mapper = new ProductMapper(null);
        Category category = new Category();
        Product product = new Product();
        product.setCategory(category);
        Unit unit = new Unit();
        ProductVariant variant = new ProductVariant();
        variant.setProduct(product);
        variant.setUnit(unit);

        assertTrue(mapper.toVariantResponse(variant).sellable());
        category.setStatus(Status.INACTIVE);
        assertTrue(mapper.toVariantSummary(variant).sellable());
        assertTrue(mapper.toVariantResponse(variant).sellable());
        assertEquals(Status.ACTIVE, product.getStatus());
        category.setStatus(Status.ACTIVE);
        product.setStatus(Status.INACTIVE);
        assertTrue(mapper.toVariantResponse(variant).sellable());
        product.setStatus(Status.ACTIVE);
        unit.setName("Gram");
        unit.setStatus(Status.INACTIVE);
        assertTrue(mapper.toVariantResponse(variant).sellable());
        assertTrue(mapper.toVariantSummary(variant).sellable());
        assertEquals("Gram", mapper.toVariantResponse(variant).unitName());
        assertEquals(Status.ACTIVE, variant.getStatus());
        unit.setStatus(Status.ACTIVE);
        assertTrue(mapper.toVariantResponse(variant).sellable());
        variant.setStatus(Status.INACTIVE);
        assertFalse(mapper.toVariantResponse(variant).sellable());
    }
}
