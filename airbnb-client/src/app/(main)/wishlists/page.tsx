"use client";

import { useEffect, useMemo, useState } from "react";
import Image from "next/image";
import Link from "next/link";
import { useSelector } from "react-redux";
import { ChevronRight, Pencil, Plus, Trash2 } from "lucide-react";
import { toast } from "sonner";
import { listingAPI, unwrapApiData } from "@/api/endpoints/listing";
import { wishlistAPI } from "@/api/endpoints/wishlist";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { useWishlistStore } from "@/hooks/useWishlistStore";
import {
  isFlakyImageHost,
  resolveListingImageUrl,
} from "@/lib/safe-image-url";
import type { RootState } from "@/store";
import { selectIsAuthenticated } from "@/features/auth/authSelectors";
import { extractApiErrorMessage } from "@/types/api.type";

interface CollectionPreviewImage {
  listingId: string;
  title: string;
  coverImageUrl: string;
}

interface CollectionWithPreview {
  categoryId: string;
  name: string;
  description?: string | null;
  itemCount: number;
  previews: CollectionPreviewImage[];
}

const placeholderImage =
  "https://images.unsplash.com/photo-1505693416388-ac5ce068fe85?q=80&w=1200&auto=format&fit=crop";

export default function WishlistsPage() {
  const isAuthenticated = useSelector(selectIsAuthenticated);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const token = useSelector((state: RootState) => state.auth.token);

  const {
    hydrateWishlist,
    createCollection,
    deleteCollection,
    collections,
    items,
    loading,
    error,
  } = useWishlistStore();
  const [previewMap, setPreviewMap] = useState<
    Record<string, CollectionPreviewImage[]>
  >({});
  const [pageLoading, setPageLoading] = useState(true);

  const [createOpen, setCreateOpen] = useState(false);
  const [createName, setCreateName] = useState("");
  const [createDescription, setCreateDescription] = useState("");
  const [creating, setCreating] = useState(false);

  const [renameTarget, setRenameTarget] = useState<CollectionWithPreview | null>(
    null,
  );
  const [renameName, setRenameName] = useState("");
  const [renameDescription, setRenameDescription] = useState("");
  const [renaming, setRenaming] = useState(false);

  const [deleteTarget, setDeleteTarget] = useState<CollectionWithPreview | null>(
    null,
  );
  const [deleting, setDeleting] = useState(false);

  useEffect(() => {
    if (authStatus !== "ready") return;
    let cancelled = false;

    const run = async () => {
      if (!isAuthenticated || !token) {
        if (!cancelled) setPageLoading(false);
        return;
      }

      if (!cancelled) setPageLoading(true);
      await hydrateWishlist(token);
      if (!cancelled) setPageLoading(false);
    };

    void run();

    return () => {
      cancelled = true;
    };
  }, [authStatus, hydrateWishlist, isAuthenticated, token]);

  useEffect(() => {
    let cancelled = false;

    const loadPreviews = async () => {
      if (!collections.length) {
        if (!cancelled) setPreviewMap({});
        return;
      }

      const nextPreviewMap: Record<string, CollectionPreviewImage[]> = {};
      const allIds = Array.from(
        new Set(
          collections.flatMap((collection) =>
            (items[collection.categoryId] || [])
              .slice(0, 4)
              .map((item) => item.listingId),
          ),
        ),
      );

      const listingsById = new Map<string, { title?: string; photos?: Array<{ photoUrl?: string; isCover?: boolean }> }>();
      if (allIds.length > 0) {
        try {
          const res = await listingAPI.getListingsByIds(allIds);
          const batchListings = unwrapApiData(res.data) ?? [];
          for (const listing of batchListings) {
            if (listing?.listingId) {
              listingsById.set(listing.listingId, listing);
            }
          }
        } catch {
          // Fall back to placeholder cards when batch lookup fails.
        }
      }

      for (const collection of collections) {
        const topFour = (items[collection.categoryId] || []).slice(0, 4);
        nextPreviewMap[collection.categoryId] = topFour.map((item) => {
          const listing = listingsById.get(item.listingId);
          const imageFromRoom = resolveListingImageUrl(
            listing?.photos?.find((photo) => photo.isCover)?.photoUrl ||
              listing?.photos?.[0]?.photoUrl,
            placeholderImage,
          );
          return {
            listingId: item.listingId,
            title: listing?.title || "Listing",
            coverImageUrl: imageFromRoom,
          };
        });
      }

      if (!cancelled) {
        setPreviewMap(nextPreviewMap);
      }
    };

    void loadPreviews();

    return () => {
      cancelled = true;
    };
  }, [collections, items]);

  const collectionsWithPreview: CollectionWithPreview[] = useMemo(() => {
    return collections.map((c) => ({
      categoryId: c.categoryId,
      name: c.name,
      description: c.description,
      itemCount: items[c.categoryId]
        ? items[c.categoryId].length
        : (c.itemCount ?? 0),
      previews: previewMap[c.categoryId] || [],
    }));
  }, [collections, items, previewMap]);

  const handleCreateCollection = async (event: React.FormEvent) => {
    event.preventDefault();
    const trimmedName = createName.trim();
    if (!token || !trimmedName || creating) return;

    try {
      setCreating(true);
      const created = await createCollection(token, {
        name: trimmedName,
        description: createDescription.trim() || undefined,
      });
      if (!created) {
        toast.error(
          useWishlistStore.getState().error ??
            "Could not create collection. Please try again.",
        );
        return;
      }
      toast.success(`Created "${created.name}".`);
      setCreateName("");
      setCreateDescription("");
      setCreateOpen(false);
    } finally {
      setCreating(false);
    }
  };

  const openRenameDialog = (collection: CollectionWithPreview) => {
    setRenameTarget(collection);
    setRenameName(collection.name);
    setRenameDescription(collection.description ?? "");
  };

  const handleRenameCollection = async (event: React.FormEvent) => {
    event.preventDefault();
    const trimmedName = renameName.trim();
    if (!token || !renameTarget || !trimmedName || renaming) return;

    try {
      setRenaming(true);
      await wishlistAPI.updateCollection(token, renameTarget.categoryId, {
        name: trimmedName,
        description: renameDescription.trim() || undefined,
      });
      await hydrateWishlist(token);
      toast.success("Collection renamed.");
      setRenameTarget(null);
    } catch (err) {
      toast.error(
        extractApiErrorMessage(
          err,
          "Could not rename collection. Please try again.",
        ),
      );
    } finally {
      setRenaming(false);
    }
  };

  const handleDeleteCollection = async () => {
    if (!token || !deleteTarget || deleting) return;

    try {
      setDeleting(true);
      await deleteCollection(token, deleteTarget.categoryId);
      const storeError = useWishlistStore.getState().error;
      if (storeError) {
        toast.error(storeError);
        return;
      }
      toast.success(`Deleted "${deleteTarget.name}".`);
      setDeleteTarget(null);
    } finally {
      setDeleting(false);
    }
  };

  if (authStatus !== "ready" || pageLoading || loading) {
    return (
      <div className="mx-auto w-full max-w-7xl px-4 pb-10 sm:px-8">
        <h1 className="text-4xl font-semibold tracking-tight text-neutral-900">
          Wishlists
        </h1>
        <p className="mt-4 text-neutral-600">Loading collections...</p>
      </div>
    );
  }

  if (!isAuthenticated) {
    return (
      <div className="mx-auto w-full max-w-7xl px-4 pb-10 sm:px-8">
        <h1 className="text-4xl font-semibold tracking-tight text-neutral-900">
          Wishlists
        </h1>
        <p className="mt-4 text-neutral-600">
          Please log in to view your collection.
        </p>
      </div>
    );
  }

  if (error && collections.length === 0) {
    return (
      <div className="mx-auto w-full max-w-7xl px-4 pb-10 sm:px-8">
        <h1 className="text-4xl font-semibold tracking-tight text-neutral-900">
          Wishlists
        </h1>
        <p className="mt-4 text-red-500">{error}</p>
      </div>
    );
  }

  return (
    <div className="mx-auto w-full max-w-7xl px-4 pb-10 sm:px-8">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <h1 className="text-5xl font-semibold tracking-tight text-neutral-900">
          Wishlists
        </h1>
        <Button
          type="button"
          onClick={() => setCreateOpen(true)}
          className="rounded-full"
        >
          <Plus className="mr-2 size-4" />
          Create collection
        </Button>
      </div>

      {collectionsWithPreview.length === 0 ? (
        <div className="mt-10 rounded-2xl border border-neutral-200 bg-white p-8">
          <p className="text-neutral-700">
            You don&apos;t have any collections.
          </p>
          <Button
            type="button"
            variant="outline"
            onClick={() => setCreateOpen(true)}
            className="mt-4 rounded-full"
          >
            <Plus className="mr-2 size-4" />
            Create your first collection
          </Button>
        </div>
      ) : (
        <section className="mt-10 grid grid-cols-1 gap-8 sm:grid-cols-2 lg:grid-cols-3">
          {collectionsWithPreview.map((collection) => (
            <div
              key={collection.categoryId}
              className="group overflow-hidden rounded-3xl border border-neutral-200 bg-white shadow-sm transition hover:shadow-md"
            >
              <Link
                href={`/wishlists/${encodeURIComponent(collection.categoryId)}`}
                className="block"
              >
                <div className="grid grid-cols-2 grid-rows-2 gap-1 bg-neutral-100 p-1">
                  {[0, 1, 2, 3].map((idx) => {
                    const preview = collection.previews[idx];
                    const previewSrc = resolveListingImageUrl(
                      preview?.coverImageUrl,
                      placeholderImage,
                    );
                    return (
                      <div
                        key={idx}
                        className="relative aspect-square overflow-hidden rounded-2xl bg-neutral-200"
                      >
                        <Image
                          src={previewSrc}
                          alt={preview?.title || collection.name}
                          fill
                          unoptimized={isFlakyImageHost(previewSrc)}
                          className="object-cover transition duration-300 group-hover:scale-105"
                          sizes="(max-width: 640px) 48vw, (max-width: 1024px) 32vw, 24vw"
                        />
                      </div>
                    );
                  })}
                </div>
              </Link>

              <div className="flex items-start justify-between gap-2 px-4 pb-4 pt-3">
                <Link
                  href={`/wishlists/${encodeURIComponent(collection.categoryId)}`}
                  className="min-w-0 flex-1"
                >
                  <p className="truncate text-2xl font-semibold text-neutral-900">
                    {collection.name}
                  </p>
                  <p className="text-sm text-neutral-500">
                    {collection.itemCount} saved
                  </p>
                </Link>
                <div className="flex shrink-0 items-center gap-1 pt-1">
                  <button
                    type="button"
                    onClick={() => openRenameDialog(collection)}
                    aria-label={`Rename ${collection.name}`}
                    className="rounded-full p-2 text-neutral-500 transition hover:bg-neutral-100 hover:text-neutral-900"
                  >
                    <Pencil className="size-4" />
                  </button>
                  <button
                    type="button"
                    onClick={() => setDeleteTarget(collection)}
                    aria-label={`Delete ${collection.name}`}
                    className="rounded-full p-2 text-neutral-500 transition hover:bg-red-50 hover:text-red-600"
                  >
                    <Trash2 className="size-4" />
                  </button>
                  <Link
                    href={`/wishlists/${encodeURIComponent(collection.categoryId)}`}
                    aria-label={`Open ${collection.name}`}
                    className="rounded-full p-2 text-neutral-500 transition hover:bg-neutral-100 hover:text-neutral-900"
                  >
                    <ChevronRight className="size-5 transition group-hover:translate-x-0.5" />
                  </Link>
                </div>
              </div>
            </div>
          ))}
        </section>
      )}

      <Dialog
        open={createOpen}
        onOpenChange={(open) => {
          if (!creating) setCreateOpen(open);
        }}
      >
        <DialogContent className="sm:max-w-md">
          <form onSubmit={handleCreateCollection}>
            <DialogHeader>
              <DialogTitle>Create collection</DialogTitle>
              <DialogDescription>
                Organize your favorite stays into a custom wishlist.
              </DialogDescription>
            </DialogHeader>
            <div className="mt-4 space-y-4">
              <div className="space-y-2">
                <label
                  htmlFor="create-collection-name"
                  className="text-sm font-medium"
                >
                  Name
                </label>
                <Input
                  id="create-collection-name"
                  value={createName}
                  onChange={(e) => setCreateName(e.target.value)}
                  placeholder="Summer getaway"
                  maxLength={50}
                  required
                />
              </div>
              <div className="space-y-2">
                <label
                  htmlFor="create-collection-description"
                  className="text-sm font-medium"
                >
                  Description (optional)
                </label>
                <Input
                  id="create-collection-description"
                  value={createDescription}
                  onChange={(e) => setCreateDescription(e.target.value)}
                  placeholder="Beachfront villas and cozy cabins"
                  maxLength={120}
                />
              </div>
            </div>
            <DialogFooter className="mt-6">
              <Button
                type="button"
                variant="outline"
                disabled={creating}
                onClick={() => setCreateOpen(false)}
              >
                Cancel
              </Button>
              <Button
                type="submit"
                disabled={creating || !createName.trim()}
              >
                {creating ? "Creating..." : "Create"}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <Dialog
        open={!!renameTarget}
        onOpenChange={(open) => {
          if (!open && !renaming) setRenameTarget(null);
        }}
      >
        <DialogContent className="sm:max-w-md">
          <form onSubmit={handleRenameCollection}>
            <DialogHeader>
              <DialogTitle>Rename collection</DialogTitle>
              <DialogDescription>
                Update the name or description for this wishlist collection.
              </DialogDescription>
            </DialogHeader>
            <div className="mt-4 space-y-4">
              <div className="space-y-2">
                <label
                  htmlFor="rename-collection-name"
                  className="text-sm font-medium"
                >
                  Name
                </label>
                <Input
                  id="rename-collection-name"
                  value={renameName}
                  onChange={(e) => setRenameName(e.target.value)}
                  maxLength={50}
                  required
                />
              </div>
              <div className="space-y-2">
                <label
                  htmlFor="rename-collection-description"
                  className="text-sm font-medium"
                >
                  Description (optional)
                </label>
                <Input
                  id="rename-collection-description"
                  value={renameDescription}
                  onChange={(e) => setRenameDescription(e.target.value)}
                  maxLength={120}
                />
              </div>
            </div>
            <DialogFooter className="mt-6">
              <Button
                type="button"
                variant="outline"
                disabled={renaming}
                onClick={() => setRenameTarget(null)}
              >
                Cancel
              </Button>
              <Button
                type="submit"
                disabled={renaming || !renameName.trim()}
              >
                {renaming ? "Saving..." : "Save"}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <AlertDialog
        open={!!deleteTarget}
        onOpenChange={(open) => {
          if (!open && !deleting) setDeleteTarget(null);
        }}
      >
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Delete collection?</AlertDialogTitle>
            <AlertDialogDescription>
              &ldquo;{deleteTarget?.name}&rdquo; and its saved items in this
              collection will be permanently removed.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel disabled={deleting}>Cancel</AlertDialogCancel>
            <AlertDialogAction
              disabled={deleting}
              onClick={(event) => {
                event.preventDefault();
                void handleDeleteCollection();
              }}
            >
              {deleting ? "Deleting..." : "Delete"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
