import { StyleSheet, View } from 'react-native';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppText as Text } from '@/components/ui/app-text';
import { useAppTheme } from '@/theme/theme-provider';
import { Typography } from '@/theme/tokens';

const KPI_RADIUS = 18;

export interface KpiTileProps {
  label: string;
  value: string;
  active: boolean;
  accent: string;
  valueColor?: string;
  onPress: () => void;
}

export function KpiTile({
  label,
  value,
  active,
  accent,
  valueColor,
  onPress,
}: KpiTileProps) {
  const { palette } = useAppTheme();

  return (
    <JellyPressable onPress={onPress} style={styles.kpiTileWrap}>
      <View
        style={[
          styles.kpiTile,
          {
            backgroundColor: palette.cardSurface,
          },
        ]}
      >
        <View style={styles.kpiLabelRow}>
          <View
            style={[
              styles.kpiIndicator,
              { backgroundColor: active ? accent : palette.fillSubtle },
            ]}
          />
          <Text
            numberOfLines={1}
            style={[
              styles.kpiLabel,
              { color: active ? accent : palette.textSecondary },
            ]}
          >
            {label}
          </Text>
        </View>
        <Text
          numberOfLines={1}
          adjustsFontSizeToFit
          minimumFontScale={0.78}
          style={[
            styles.kpiValue,
            Typography.tabular,
            { color: valueColor ?? palette.text },
          ]}
        >
          {value}
        </Text>
      </View>
    </JellyPressable>
  );
}

const styles = StyleSheet.create({
  kpiTileWrap: {
    flex: 1,
  },
  kpiTile: {
    borderRadius: KPI_RADIUS,
    paddingHorizontal: 13,
    paddingVertical: 11,
    gap: 5,
  },
  kpiLabelRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  kpiIndicator: {
    width: 7,
    height: 7,
    borderRadius: 4,
  },
  kpiLabel: {
    flex: 1,
    fontSize: 12,
    fontWeight: '600',
  },
  kpiValue: {
    fontSize: 18,
    fontWeight: '700',
    letterSpacing: -0.3,
  },
});
