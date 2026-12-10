import type { Metadata } from "next";
import { PlaceDiscovery } from "@/components/place-discovery";

export const metadata: Metadata = {
  title: "Địa điểm · VibeSocial",
};

export default function PlacesDiscoveryRoute() {
  return <PlaceDiscovery />;
}
