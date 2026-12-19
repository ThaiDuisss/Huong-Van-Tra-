package org.hvtra.catalog.service.impl;

import org.hvtra.catalog.dto.request.BomItemRequest;
import org.hvtra.catalog.dto.response.BomItemResponse;
import org.hvtra.catalog.entity.BomItem;
import org.hvtra.catalog.entity.Ingredient;
import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.catalog.exception.ResourceNotFoundException;
import org.hvtra.catalog.mapper.BomItemMapper;
import org.hvtra.catalog.repository.BomItemRepository;
import org.hvtra.catalog.repository.IngredientRepository;
import org.hvtra.catalog.repository.ProductVariantRepository;
import org.hvtra.catalog.repository.UnitRepository;
import org.hvtra.catalog.service.BomItemService;
import org.hvtra.catalog.service.UnitService;
import org.hvtra.catalog.taste.TasteComposition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class BomItemServiceImpl implements BomItemService {
    private final BomItemRepository repository;
    private final ProductVariantRepository productVariantRepository;
    private final IngredientRepository ingredientRepository;
    private final UnitRepository unitRepository;
    private final UnitService unitService;
    private final BomItemMapper mapper;
    private final TasteComposition composition;

    public BomItemServiceImpl(
            BomItemRepository repository,
            ProductVariantRepository productVariantRepository,
            IngredientRepository ingredientRepository,
            UnitRepository unitRepository,
            BomItemMapper mapper,
            TasteComposition composition) {
        this(repository, productVariantRepository, ingredientRepository, unitRepository, null,
                mapper, composition);
    }

    @Autowired
    public BomItemServiceImpl(
            BomItemRepository repository,
            ProductVariantRepository productVariantRepository,
            IngredientRepository ingredientRepository,
            UnitRepository unitRepository,
            UnitService unitService,
            BomItemMapper mapper,
            TasteComposition composition) {
        this.repository = repository;
        this.productVariantRepository = productVariantRepository;
        this.ingredientRepository = ingredientRepository;
        this.unitRepository = unitRepository;
        this.unitService = unitService;
        this.mapper = mapper;
        this.composition = composition;
    }

    @Override
    public List<BomItemResponse> findByVariant(UUID productVariantId) {
        return repository.findByProductVariantId(productVariantId).stream()
                .map(mapper::toResponse)
                .toList();
    }

    @Override
    public Map<UUID, List<BomItemResponse>> findByVariantIds(Collection<UUID> productVariantIds) {
        if (productVariantIds == null || productVariantIds.isEmpty()) {
            return Map.of();
        }
        return repository.findByProductVariantIdIn(productVariantIds).stream()
                .collect(Collectors.groupingBy(
                        BomItem::getProductVariantId,
                        Collectors.mapping(mapper::toResponse, Collectors.toList())
                ));
    }

    @Override
    @Transactional
    public List<BomItemResponse> replaceForVariant(UUID productVariantId, List<BomItemRequest> items) {
        if (composition != null) {
            composition.lockWrites();
        }
        if (!productVariantRepository.existsById(productVariantId)) {
            throw new ResourceNotFoundException("Product variant", productVariantId);
        }
        if (composition != null) {
            productVariantRepository.findByIdForUpdate(productVariantId);
        }

        List<UUID> ingredientIds = items.stream().map(BomItemRequest::ingredientId).distinct().toList();
        List<UUID> unitIds = items.stream().map(BomItemRequest::unitId).distinct().toList();

        Map<UUID, Ingredient> ingredientById = ingredientRepository.findAllById(ingredientIds).stream()
                .collect(Collectors.toMap(Ingredient::getId, Function.identity()));
        Map<UUID, Unit> unitById = unitRepository.findAllById(unitIds).stream()
                .collect(Collectors.toMap(Unit::getId, Function.identity()));
        boolean checkExisting = ingredientById.values().stream().anyMatch(i -> i.getStatus() != Status.ACTIVE)
                || unitById.values().stream().anyMatch(u -> u.getStatus() != Status.ACTIVE);
        Map<UUID, UUID> previousUnits = checkExisting
                ? repository.findByProductVariantId(productVariantId).stream()
                        .collect(Collectors.toMap(b -> b.getIngredient().getId(), b -> b.getUnit().getId(), (a, b) -> a))
                : Map.of();

        Set<UUID> hierarchyUnitIds = new HashSet<>(unitIds);
        ingredientById.values().stream()
                .filter(ing -> ing.getUnit() != null && ing.getUnit().getId() != null)
                .map(ing -> ing.getUnit().getId())
                .forEach(hierarchyUnitIds::add);
        Map<UUID, UUID> rootUnitById = unitService != null
                ? unitService.resolveRootUnitIds(hierarchyUnitIds)
                : Map.of();

        List<BomItem> toSave = items.stream().map(itemRequest -> {
            Ingredient ingredient = ingredientById.get(itemRequest.ingredientId());
            if (ingredient == null) {
                throw new ResourceNotFoundException("Ingredient", itemRequest.ingredientId());
            }
            if (Boolean.TRUE.equals(ingredient.getIsDeleted())) {
                throw new BadRequestException("Ingredient with id " + itemRequest.ingredientId() + " is deleted");
            }
            Unit unit = unitById.get(itemRequest.unitId());
            if (unit == null) {
                throw new ResourceNotFoundException("Unit", itemRequest.unitId());
            }
            if (Boolean.TRUE.equals(unit.getIsDeleted())) {
                throw new BadRequestException("Unit with id " + itemRequest.unitId() + " is deleted");
            }
            if (ingredient.getStatus() != Status.ACTIVE && !previousUnits.containsKey(ingredient.getId())) {
                throw new BadRequestException("Không thể thêm nguyên liệu đã ngừng hoạt động vào định mức");
            }
            if (unit.getStatus() != Status.ACTIVE && !unit.getId().equals(previousUnits.get(ingredient.getId()))) {
                throw new BadRequestException("Không thể chọn đơn vị đã ngừng hoạt động cho định mức");
            }
            if (ingredient.getUnit() != null && unitService != null) {
                UUID candidateRoot = rootUnitById.get(unit.getId());
                UUID ingredientRoot = rootUnitById.get(ingredient.getUnit().getId());
                if (candidateRoot == null || !candidateRoot.equals(ingredientRoot)) {
                    throw new BadRequestException(
                            "Đơn vị trong định mức phải là đơn vị gốc của nguyên liệu hoặc đơn vị quy đổi từ đơn vị gốc đó");
                }
            }

            BomItem item = new BomItem();
            item.setProductVariantId(productVariantId);
            item.setIngredient(ingredient);
            item.setQuantity(itemRequest.quantity());
            item.setUnit(unit);
            item.setWasteRate(itemRequest.wasteRate());
            return item;
        }).toList();

        repository.deleteByProductVariantId(productVariantId);
        List<BomItem> saved = repository.saveAll(toSave);
        if (composition != null) {
            composition.changedVariant(productVariantId);
        }
        return saved.stream().map(mapper::toResponse).toList();
    }
}
