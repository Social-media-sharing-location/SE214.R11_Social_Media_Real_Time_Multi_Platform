import type { Metadata } from "next";
import { OutingHub } from "@/components/outings/outing-hub";

export const metadata: Metadata = {
  title: "Chọn quán cùng bạn · VibeSocial",
};

export default function OutingsPage() {
  return <OutingHub />;
}
