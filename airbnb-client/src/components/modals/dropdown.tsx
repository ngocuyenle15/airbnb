import {
  CircleQuestionMark,
  Globe,
  Heart,
  Home,
  Settings,
  User,
} from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { useDispatch, useSelector } from "react-redux";
import { selectIsAuthenticated } from "@/features/auth/authSelectors";
import { logoutThunk } from "@/features/auth/authSlice";
import { hasRealmRole } from "@/lib/jwt";
import type { AppDispatch, RootState } from "@/store";
import { Separator } from "../ui/separator";

function Dropdown({ onClose }: { onClose?: () => void }) {
  const dispatch = useDispatch<AppDispatch>();

  const isAuthenticated = useSelector(selectIsAuthenticated);
  const token = useSelector((state: RootState) => state.auth.token);
  const isHost = Boolean(token && hasRealmRole(token, "HOST"));
  const hostHref = !isAuthenticated
    ? "/login"
    : isHost
      ? "/host"
      : "/host/become";

  return (
    <div className="absolute right-0 mt-3 w-[280px] bg-white rounded-2xl shadow-xl overflow-hidden border z-30">
      {/* auth section */}
      {isAuthenticated && (
        <>
          <div className="py-2">
            <Link
              href="/wishlists"
              onClick={onClose}
              className="flex items-center gap-3 px-4 py-2 hover:bg-gray-100 cursor-pointer"
            >
              <Heart size={18} />
              <p>Danh sách yêu thích</p>
            </Link>
            <Link
              href="/trips"
              onClick={onClose}
              className="flex items-center gap-3 px-4 py-2 hover:bg-gray-100 cursor-pointer"
            >
              <Home size={18} />
              <p>Chuyến đi</p>
            </Link>
            <Link
              href="/users/profile/about"
              onClick={onClose}
              className="flex items-center gap-3 px-4 py-2 hover:bg-gray-100 cursor-pointer"
            >
              <User size={18} />
              <p>Hồ sơ</p>
            </Link>
          </div>
          <Separator />
        </>
      )}

      <div className="py-2 text-gray-500">
        {isAuthenticated && (
          <div className="flex items-center gap-3 px-4 py-2">
            <Settings size={18} />
            <p>Cài đặt tài khoản</p>
          </div>
        )}

        <div className="flex items-center gap-3 px-4 py-2">
          <Globe size={18} />
          <p>Ngôn ngữ và loại tiền tệ</p>
        </div>
        <div className="flex items-center gap-3 px-4 py-2">
          <CircleQuestionMark size={18} />
          <p>Trung tâm trợ giúp</p>
        </div>
      </div>

      <Separator />
      <Link
        href={hostHref}
        onClick={onClose}
        className="flex my-2 py-1 px-4 hover:bg-gray-100 cursor-pointer"
      >
        <div>
          <p className="font-semibold">
            {isHost ? "Chuyển sang chế độ đón tiếp khách" : "Trở thành chủ nhà"}
          </p>
          <p className="text-sm text-gray-500">
            Bắt đầu đón tiếp khách và kiếm thêm thu nhập thật dễ dàng.
          </p>
        </div>
        <Image
          src="/header/host.png"
          alt="Trở thành chủ nhà"
          width={60}
          height={60}
          className="w-15 object-contain"
        />
      </Link>

      <div className="flex flex-col space-y-2 my-2 py-1 px-4 text-gray-500">
        <p>Giới thiệu chủ nhà</p>
        <p>Tìm đồng chủ nhà</p>
        <p>Thẻ quà tặng</p>
      </div>

      <Separator />

      {isAuthenticated ? (
        <button
          type="button"
          onClick={() => {
            onClose?.();
            void dispatch(logoutThunk());
          }}
          className="my-2 w-full cursor-pointer px-4 py-1 text-left hover:bg-gray-100"
        >
          Đăng xuất
        </button>
      ) : (
        <div className="my-2 flex flex-col py-1">
          <Link
            href="/login"
            onClick={onClose}
            className="px-4 py-2 font-semibold hover:bg-gray-100"
          >
            Đăng nhập
          </Link>
          <Link
            href="/register"
            onClick={onClose}
            className="px-4 py-2 hover:bg-gray-100"
          >
            Đăng ký
          </Link>
        </div>
      )}
    </div>
  );
}

export default Dropdown;
