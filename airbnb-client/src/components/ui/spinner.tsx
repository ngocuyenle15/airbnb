import { cn } from "@/lib/utils";
import { HugeiconsIcon } from "@hugeicons/react";
import { Loading03Icon } from "@hugeicons/core-free-icons";

function Spinner({ className, ...props }: React.ComponentProps<"output">) {
  return (
    <output aria-label="Đang tải" className={className} {...props}>
      <HugeiconsIcon
        icon={Loading03Icon}
        strokeWidth={2}
        aria-hidden="true"
        className={cn("size-4 animate-spin")}
      />
    </output>
  );
}

export { Spinner };
