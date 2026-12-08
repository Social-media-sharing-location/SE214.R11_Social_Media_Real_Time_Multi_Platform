import type { Metadata } from "next";
import { TasteProfile } from "@/components/taste-profile";

export const metadata: Metadata = {
  title: "Gu của bạn · VibeSocial",
};

export default function TasteRoute() {
  return <TasteProfile />;
}
