import { useMemo, useState, type ComponentProps } from "react";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";

type Props = Omit<ComponentProps<typeof SearchableDropdown>, "onSearch" | "onLoadMore" | "hasMore" | "loading"> & {
    loading?: boolean;
};

// These callers already supply the complete list (including compatible BOM units).
// Search stays local; there is no next API page to request.
const noMoreOptions = () => {};

export function LocalSearchableDropdown({ options, loading = false, ...props }: Props) {
    const [search, setSearch] = useState("");
    const filteredOptions = useMemo(() => {
        const term = search.trim().toLocaleLowerCase("vi-VN");
        return options.filter((option) => option.name.toLocaleLowerCase("vi-VN").includes(term));
    }, [options, search]);

    return (
        <SearchableDropdown
            {...props}
            options={filteredOptions}
            onSearch={setSearch}
            onLoadMore={noMoreOptions}
            hasMore={false}
            loading={loading}
        />
    );
}
