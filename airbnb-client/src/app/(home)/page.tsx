"use client";

import { useEffect, useRef, useState } from "react";
import { ChevronLeft, ChevronRight } from "lucide-react";
import Link from "next/link";
import {
  type HomeSectionResponse,
  listingAPI,
  unwrapApiData,
} from "@/api/endpoints/listing";
import ListingCard from "@/components/cards/ListingCard";
import { useAuthSubject } from "@/hooks/useAuthSubject";
import { useWishlistStore } from "@/hooks/useWishlistStore";
import useLoginModal from "@/hooks/userLoginModal";
import { authStorage } from "@/lib/auth-storage";
import { useSelector } from "react-redux";
import { selectIsAuthenticated } from "@/features/auth/authSelectors";
import { LoadingScreen } from "@/components/loading-screen";
import type { RootState } from "@/store";
import { placeLabel } from "@/lib/labels";
import { backendMessage } from "@/lib/backend-messages";

function SectionViewAllCard({ href }: { href: string }) {
  return (
    <Link href={href} className="group flex w-full flex-col gap-2">
      <div className="flex aspect-square w-full items-center justify-center rounded-2xl border border-neutral-300 bg-white transition hover:border-neutral-900 hover:shadow-sm">
        <div className="flex flex-col items-center gap-2 text-center">
          <div className="flex size-11 items-center justify-center rounded-full bg-neutral-900 text-white transition group-hover:bg-neutral-800">
            <ChevronRight size={18} className="translate-x-px" />
          </div>
          <span className="text-sm font-semibold text-neutral-900">
            Xem tất cả
          </span>
        </div>
      </div>
    </Link>
  );
}

/** The backend sends English section titles. */
function sectionTitle(section: HomeSectionResponse) {
  if (section.sectionKey === "recommendations-for-you") return "Đề xuất cho bạn";
  if (section.sectionKey === "recently-viewed") return "Đã xem gần đây";
  const place = section.city || section.country;
  return section.sectionKey.startsWith("browse-") && place
    ? `Chỗ ở tại ${placeLabel(place)}`
    : section.title;
}

export default function Home() {
  const [sections, setSections] = useState<HomeSectionResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [errorMessage, setErrorMessage] = useState("");
  const scrollRefs = useRef<Record<string, HTMLDivElement | null>>({});
  const loginModal = useLoginModal();
  const isAuthenticated = useSelector(selectIsAuthenticated);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const token = useSelector((state: RootState) => state.auth.token);
  // Not the token: a silent token refresh must not send the page back to the loading screen.
  const userSub = useAuthSubject();

  const { hydrateWishlist, toggleListing, listingMap, pendingByListingId } =
    useWishlistStore();

  useEffect(() => {
    if (authStatus !== "ready") return;

    let cancelled = false;
    const requestToken = userSub ? authStorage.getAccessToken() : null;

    const fetchHomeSections = async () => {
      setLoading(true);
      try {
        if (isAuthenticated && requestToken) {
          try {
            const personalizedResponse = await listingAPI.getHomeSections(
              undefined,
              requestToken,
            );
            if (cancelled) return;
            if (personalizedResponse.data.code === 1000) {
              setSections(unwrapApiData(personalizedResponse.data));
              setErrorMessage("");
              return;
            }
          } catch {
            if (cancelled) return;
            // Fall back to public sections if personalized request fails.
          }
        }

        const response = await listingAPI.getPublicHomeSections(undefined);
        if (cancelled) return;

        if (response.data.code === 1000) {
          setSections(unwrapApiData(response.data));
          setErrorMessage("");
        } else {
          setErrorMessage(
            backendMessage(response.data.message) ?? "Không thể tải danh sách chỗ ở.",
          );
        }
      } catch {
        if (cancelled) return;
        setErrorMessage(
          "Không thể kết nối tới máy chủ. Vui lòng thử lại sau.",
        );
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    };

    void fetchHomeSections();

    return () => {
      cancelled = true;
    };
  }, [authStatus, isAuthenticated, userSub]);

  useEffect(() => {
    if (authStatus !== "ready") return;
    if (!userSub) return;
    const requestToken = authStorage.getAccessToken();
    if (!requestToken) return;
    void hydrateWishlist(requestToken);
  }, [authStatus, hydrateWishlist, userSub]);

  const handleToggleWishlist = async (listingId: string) => {
    const authToken =
      token ??
      (typeof window !== "undefined" ? authStorage.getAccessToken() : null);

    if (!authToken) {
      loginModal.onOpen();
      return;
    }

    await toggleListing(authToken, listingId);
  };

  const scroll = (key: string, direction: "left" | "right") => {
    const container = scrollRefs.current[key];
    if (!container) return;

    const scrollAmount = container.clientWidth * 0.8;
    container.scrollBy({
      left: direction === "left" ? -scrollAmount : scrollAmount,
      behavior: "smooth",
    });
  };

  if (loading) return <LoadingScreen />;
  if (errorMessage)
    return <div className="py-8 text-center text-red-500">{errorMessage}</div>;

  if (sections.length === 0) {
    return (
      <div className="mx-auto flex max-w-md flex-col items-center justify-center px-4 py-20 text-center">
        <p className="text-lg font-semibold text-neutral-900">
          Hiện chưa có chỗ ở nào
        </p>
        <p className="mt-2 text-sm text-neutral-500">
          Khám phá tất cả chỗ ở hoặc quay lại sau để xem những nơi mới đăng.
        </p>
        <Link
          href="/search"
          className="mt-5 inline-flex items-center justify-center rounded-full bg-neutral-900 px-5 py-2.5 text-sm font-semibold text-white transition hover:bg-neutral-800"
        >
          Xem tất cả chỗ ở
        </Link>
      </div>
    );
  }

  return (
    <div className="mx-auto w-full max-w-630 px-4 pb-10 sm:px-8 lg:px-10 xl:px-24">
      <div className="flex flex-col gap-12">
        {sections.map((section) => (
          <section
            key={section.sectionKey}
            className="group relative space-y-4"
          >
            <div className="flex items-center justify-between pr-2">
              {section.viewAllHref ? (
                <Link
                  href={section.viewAllHref}
                  className="group/title inline-flex items-center gap-1"
                >
                  <h2 className="text-xl font-bold tracking-tight text-neutral-900 group-hover/title:underline md:text-2xl">
                    {sectionTitle(section)}
                  </h2>
                  <ChevronRight size={24} className="mt-0.5" />
                </Link>
              ) : (
                <h2 className="text-xl font-bold tracking-tight text-neutral-900 md:text-2xl">
                  {sectionTitle(section)}
                </h2>
              )}

              <div className="hidden items-center gap-3 md:flex">
                <button
                  type="button"
                  aria-label={`Cuộn ${sectionTitle(section)} sang trái`}
                  onClick={() => scroll(section.sectionKey, "left")}
                  className="flex h-8 w-8 items-center justify-center rounded-full border border-neutral-300 bg-white shadow-sm transition hover:bg-neutral-50"
                >
                  <ChevronLeft size={18} />
                </button>
                <button
                  type="button"
                  aria-label={`Cuộn ${sectionTitle(section)} sang phải`}
                  onClick={() => scroll(section.sectionKey, "right")}
                  className="flex h-8 w-8 items-center justify-center rounded-full border border-neutral-300 bg-white shadow-sm transition hover:bg-neutral-50"
                >
                  <ChevronRight size={18} />
                </button>
              </div>
            </div>

            <div
              ref={(el) => {
                scrollRefs.current[section.sectionKey] = el;
              }}
              className="no-scrollbar flex w-full gap-4 overflow-x-auto scroll-smooth"
              style={{
                scrollSnapType: "x mandatory",
                WebkitOverflowScrolling: "touch",
              }}
            >
              {section.listings.map((listing) => (
                <div
                  key={listing.listingId}
                  className="
                    flex-none
                    basis-[72%]
                    md:basis-[calc((100%-4*1rem)/5)]
                    lg:basis-[calc((100%-6*1rem)/7)]
                  "
                  style={{ scrollSnapAlign: "start" }}
                >
                  <ListingCard
                    listing={{
                      ...listing,
                      isGuestFavorite: listing.rating >= 4.8,
                    }}
                    wished={!!listingMap[listing.listingId]}
                    wishlistLoading={!!pendingByListingId[listing.listingId]}
                    onToggleWishlist={() =>
                      handleToggleWishlist(listing.listingId)
                    }
                  />
                </div>
              ))}

              {section.hasMore ? (
                <div
                  className="
                    flex-none
                    basis-[72%]
                    md:basis-[calc((100%-4*1rem)/5)]
                    lg:basis-[calc((100%-6*1rem)/7)]
                  "
                  style={{ scrollSnapAlign: "start" }}
                >
                  <SectionViewAllCard href={section.viewAllHref ?? "/search"} />
                </div>
              ) : null}
            </div>
          </section>
        ))}
      </div>
    </div>
  );
}
