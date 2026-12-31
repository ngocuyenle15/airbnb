import Link from "next/link";

export default function NotFound() {
  return (
    <div className="flex min-h-[70vh] items-center justify-center bg-white px-4 py-16">
      <div className="w-full max-w-md rounded-3xl border border-[#ebebeb] bg-white p-8 text-center shadow-sm">
        <p className="text-xs font-semibold uppercase tracking-[0.18em] text-[#ff385c]">
          404 · Không tìm thấy
        </p>
        <h1 className="mt-3 text-2xl font-semibold tracking-tight text-[#222222]">
          Chúng tôi không tìm thấy trang này
        </h1>
        <p className="mt-2 text-sm leading-6 text-zinc-500">
          Chỗ ở hoặc trang bạn tìm có thể đã được chuyển đi hoặc không còn tồn
          tại.
        </p>
        <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
          <Link
            href="/"
            className="inline-flex items-center justify-center rounded-full bg-[#ff385c] px-5 py-2.5 text-sm font-semibold text-white transition hover:bg-[#e61e4d]"
          >
            Về trang chủ
          </Link>
          <Link
            href="/search"
            className="inline-flex items-center justify-center rounded-full border border-[#dddddd] px-5 py-2.5 text-sm font-semibold text-[#222222] transition hover:border-[#222222]"
          >
            Khám phá chỗ ở
          </Link>
        </div>
      </div>
    </div>
  );
}
