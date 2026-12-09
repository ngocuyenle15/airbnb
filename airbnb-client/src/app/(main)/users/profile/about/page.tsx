"use client";

import { Camera } from "lucide-react";
import { useRouter, useSearchParams } from "next/navigation";
import {
  Suspense,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { useDispatch, useSelector } from "react-redux";
import { toast } from "sonner";
import authAPI, { type MeResponse } from "@/api/endpoints/auth";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import {
  selectCurrentUser,
  selectIsAuthenticated,
} from "@/features/auth/authSelectors";
import { fetchMeThunk } from "@/features/auth/authSlice";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { parseJwt } from "@/lib/jwt";
import type { AppDispatch, RootState } from "@/store";

type ProfileFormState = {
  firstName: string;
  lastName: string;
  dateOfBirth: string;
  gender: string;
  bio: string;
};

const initialForm: ProfileFormState = {
  firstName: "",
  lastName: "",
  dateOfBirth: "",
  gender: "",
  bio: "",
};

const extractApiMessage = (error: unknown, fallbackMessage: string) => {
  const maybeAxiosError = error as {
    response?: { data?: { message?: string } };
    message?: string;
  };

  return (
    maybeAxiosError?.response?.data?.message ??
    maybeAxiosError?.message ??
    fallbackMessage
  );
};

const extractResponseMessage = (response: unknown, fallbackMessage: string) => {
  const maybeResponse = response as { data?: { message?: string } };

  return maybeResponse.data?.message ?? fallbackMessage;
};

export default function AboutPage() {
  return (
    <Suspense
      fallback={
        <div className="rounded-2xl border bg-white p-6">
          Loading profile...
        </div>
      }
    >
      <AboutPageContent />
    </Suspense>
  );
}

function AboutPageContent() {
  const dispatch = useDispatch<AppDispatch>();
  const router = useRouter();
  const searchParams = useSearchParams();
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const user = useSelector(selectCurrentUser);
  const isAuthenticated = useSelector(selectIsAuthenticated);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const token = useSelector((state: RootState) => state.auth.token);

  const [profile, setProfile] = useState<MeResponse | null>(null);
  const [form, setForm] = useState<ProfileFormState>(initialForm);
  const [loading, setLoading] = useState(true);
  const { run: runSave, pending: saving } = useSingleFlight();
  const { run: runUpload, pending: uploading } = useSingleFlight();
  const [errorMessage, setErrorMessage] = useState("");

  const isEditMode = searchParams.get("editMode") === "true";

  const displayName = useMemo(() => {
    if (profile?.fullName) return profile.fullName;
    const firstName = profile?.firstName ?? "";
    const lastName = profile?.lastName ?? "";
    return `${firstName} ${lastName}`.trim() || "Guest";
  }, [profile]);

  const avatarUrl = profile?.avatarUrl ?? user?.avatarUrl;

  // M3: profile is loaded per user identity, not per token string, so a silent token refresh
  // does not re-fetch. The latest token is read through a ref when a request is made.
  const userSub = useMemo(
    () => (token ? (parseJwt(token)?.sub ?? null) : null),
    [token],
  );
  const tokenRef = useRef(token);
  useEffect(() => {
    tokenRef.current = token;
  }, [token]);
  // True once the user has typed into the form; such edits must not be overwritten by reloads.
  const formDirtyRef = useRef(false);

  const syncForm = useCallback((nextProfile: MeResponse) => {
    formDirtyRef.current = false;
    setForm({
      firstName: nextProfile.firstName ?? "",
      lastName: nextProfile.lastName ?? "",
      dateOfBirth: nextProfile.dateOfBirth ?? "",
      gender: nextProfile.gender ?? "",
      bio: nextProfile.bio ?? "",
    });
  }, []);

  useEffect(() => {
    if (authStatus !== "ready") return;
    let cancelled = false;
    // A different user must never inherit the previous user's unsaved edits.
    formDirtyRef.current = false;
    const currentToken = tokenRef.current;
    if (!userSub || !currentToken) {
      setLoading(false);
      return;
    }

    setLoading(true);
    setErrorMessage("");
    authAPI
      .getMe(currentToken)
      .then((response) => {
        if (cancelled) return;
        const nextProfile = response.data?.data ?? null;
        if (!nextProfile) {
          setErrorMessage("Unable to load profile.");
        }
        setProfile(nextProfile);
        if (nextProfile && !formDirtyRef.current) {
          syncForm(nextProfile);
        }
      })
      .catch(() => {
        if (!cancelled) setErrorMessage("Unable to load profile.");
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [authStatus, syncForm, userSub]);

  const toggleEditMode = (enabled: boolean) => {
    // Leaving edit mode discards unsaved edits.
    if (!enabled && profile) syncForm(profile);
    router.push(
      enabled ? "/users/profile/about?editMode=true" : "/users/profile/about",
    );
  };

  const onChangeField = (field: keyof ProfileFormState, value: string) => {
    formDirtyRef.current = true;
    setForm((prev) => ({ ...prev, [field]: value }));
  };

  const onSaveProfile = () =>
    runSave(async () => {
      const accessToken = tokenRef.current;
      if (!accessToken) return;

      setErrorMessage("");
      try {
        const response = await authAPI.updateMe(accessToken, {
          firstName: form.firstName.trim() || undefined,
          lastName: form.lastName.trim() || undefined,
          dateOfBirth: form.dateOfBirth || undefined,
          gender: form.gender.trim(),
          bio: form.bio.trim(),
        });
        const nextProfile = response.data?.data;
        if (nextProfile) {
          setProfile(nextProfile);
          syncForm(nextProfile);
        }
        await dispatch(fetchMeThunk(accessToken));
        toast.success(
          extractResponseMessage(response, "Profile updated successfully."),
        );
        // Not toggleEditMode(false): its closure still holds the pre-save profile.
        router.push("/users/profile/about");
      } catch (error) {
        const message = extractApiMessage(error, "Unable to update profile.");
        setErrorMessage(message);
        toast.error(message);
      }
    });

  const onUploadAvatar = (file: File) =>
    runUpload(async () => {
      const accessToken = tokenRef.current;
      if (!accessToken) return;

      setErrorMessage("");
      try {
        const response = await authAPI.uploadAvatar(accessToken, file);
        const nextProfile = response.data?.data;
        if (nextProfile) {
          setProfile(nextProfile);
          if (!formDirtyRef.current) syncForm(nextProfile);
        }
        await dispatch(fetchMeThunk(accessToken));
        toast.success(
          extractResponseMessage(response, "Avatar updated successfully."),
        );
      } catch (error) {
        const message = extractApiMessage(error, "Unable to upload avatar.");
        setErrorMessage(message);
        toast.error(message);
      }
    });

  const initials =
    `${form.firstName.slice(0, 1)}${form.lastName.slice(0, 1)}`
      .trim()
      .toUpperCase() || "U";

  if (authStatus !== "ready") {
    return (
      <div className="rounded-2xl border bg-white p-6">Loading profile...</div>
    );
  }

  if (!isAuthenticated) {
    return (
      <div className="rounded-2xl border bg-white p-6">
        Please login to view your profile.
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <h1 className="text-3xl font-semibold">About me</h1>
        <Button variant="outline" onClick={() => toggleEditMode(!isEditMode)}>
          {isEditMode ? "Cancel" : "Edit"}
        </Button>
      </div>

      <Card className="rounded-2xl border bg-white shadow-sm">
        <CardContent className="space-y-6 pt-2">
          <div className="flex flex-col items-center gap-4 md:flex-row md:items-start md:justify-between">
            <div className="flex items-center gap-4">
              <Avatar className="size-24">
                <AvatarImage src={avatarUrl || undefined} alt="User avatar" />
                <AvatarFallback className="text-2xl">{initials}</AvatarFallback>
              </Avatar>

              <div>
                <h2 className="text-xl font-semibold">{displayName}</h2>
                <p className="text-sm text-neutral-500">
                  {profile?.isHost ? "Host" : "Guest"}
                </p>
              </div>
            </div>

            {isEditMode && (
              <>
                <input
                  ref={fileInputRef}
                  type="file"
                  className="hidden"
                  accept="image/jpeg,image/png,image/webp"
                  onChange={(event) => {
                    const file = event.target.files?.[0];
                    event.target.value = "";
                    if (!file) return;
                    if (
                      !["image/jpeg", "image/png", "image/webp"].includes(
                        file.type.toLowerCase(),
                      )
                    ) {
                      toast.error("Only JPG, PNG, and WebP images are supported.");
                      return;
                    }
                    if (file.size > 5 * 1024 * 1024) {
                      toast.error("Avatar image must be 5 MB or smaller.");
                      return;
                    }
                    void onUploadAvatar(file);
                  }}
                />
                <Button
                  variant="outline"
                  onClick={() => fileInputRef.current?.click()}
                  disabled={uploading}
                >
                  <Camera className="mr-2 size-4" />
                  {uploading ? "Uploading..." : "Change avatar"}
                </Button>
              </>
            )}
          </div>

          {loading ? (
            <p className="text-sm text-neutral-500">Loading profile...</p>
          ) : (
            <div className="grid gap-4 md:grid-cols-2">
              <div className="space-y-2">
                <p className="text-sm font-medium">First name</p>
                <Input
                  value={form.firstName}
                  readOnly={!isEditMode}
                  onChange={(event) =>
                    onChangeField("firstName", event.target.value)
                  }
                />
              </div>
              <div className="space-y-2">
                <p className="text-sm font-medium">Last name</p>
                <Input
                  value={form.lastName}
                  readOnly={!isEditMode}
                  onChange={(event) =>
                    onChangeField("lastName", event.target.value)
                  }
                />
              </div>
              <div className="space-y-2">
                <p className="text-sm font-medium">Date of birth</p>
                <Input
                  type="date"
                  value={form.dateOfBirth}
                  readOnly={!isEditMode}
                  onChange={(event) =>
                    onChangeField("dateOfBirth", event.target.value)
                  }
                />
              </div>
              <div className="space-y-2">
                <p className="text-sm font-medium">Gender</p>
                <select
                  value={form.gender}
                  disabled={!isEditMode}
                  onChange={(event) =>
                    onChangeField("gender", event.target.value)
                  }
                  className="flex h-9 w-full rounded-md border border-input bg-transparent px-3 py-1 text-base shadow-xs transition-[color,box-shadow] outline-none focus-visible:border-ring focus-visible:ring-[3px] focus-visible:ring-ring/50 disabled:cursor-not-allowed disabled:opacity-60 md:text-sm"
                >
                  <option value="">Not specified</option>
                  <option value="male">Male</option>
                  <option value="female">Female</option>
                  <option value="other">Other</option>
                  <option value="prefer_not_to_say">Prefer not to say</option>
                </select>
              </div>
              <div className="space-y-2 md:col-span-2">
                <p className="text-sm font-medium">Bio</p>
                <Textarea
                  value={form.bio}
                  readOnly={!isEditMode}
                  onChange={(event) => onChangeField("bio", event.target.value)}
                  placeholder="Tell us about yourself"
                />
              </div>
            </div>
          )}

          {errorMessage && (
            <p className="text-sm text-red-500">{errorMessage}</p>
          )}

          {isEditMode && (
            <div className="flex justify-end">
              <Button
                onClick={() => void onSaveProfile()}
                disabled={saving || uploading}
              >
                {saving ? "Saving..." : "Save changes"}
              </Button>
            </div>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
