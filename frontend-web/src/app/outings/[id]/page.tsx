import type { Metadata } from "next";
import { OutingDetail } from "@/components/outings/outing-detail";
import { decodeRoute } from "@/lib/route";

export const metadata: Metadata = {
  title: "Cuộc hẹn chọn quán · VibeSocial",
};

export default async function OutingPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <OutingDetail id={decodeRoute(id)} />;
}
